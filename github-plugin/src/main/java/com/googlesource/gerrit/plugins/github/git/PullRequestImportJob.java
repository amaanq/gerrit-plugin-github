// Copyright (C) 2013 The Android Open Source Project
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.
package com.googlesource.gerrit.plugins.github.git;

import static com.google.gerrit.entities.RefNames.REFS_HEADS;

import com.google.common.base.Strings;
import com.google.common.util.concurrent.Striped;
import com.google.gerrit.entities.Account;
import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.Change.Id;
import com.google.gerrit.entities.Project;
import com.google.gerrit.entities.Project.NameKey;
import com.google.gerrit.extensions.restapi.BadRequestException;
import com.google.gerrit.extensions.restapi.ResourceConflictException;
import com.google.gerrit.extensions.restapi.UnprocessableEntityException;
import com.google.gerrit.server.account.AccountImporter;
import com.google.gerrit.server.account.externalids.ExternalId;
import com.google.gerrit.server.account.externalids.ExternalIds;
import com.google.gerrit.server.config.AuthConfig;
import com.google.gerrit.server.git.GitRepositoryManager;
import com.google.gerrit.server.project.InvalidChangeOperationException;
import com.google.gerrit.server.project.ProjectCache;
import com.google.gerrit.server.project.ProjectState;
import com.google.inject.Inject;
import com.google.inject.assistedinject.Assisted;
import com.googlesource.gerrit.plugins.github.git.GitJobStatus.Code;
import com.googlesource.gerrit.plugins.github.oauth.GitHubLogin;
import com.googlesource.gerrit.plugins.github.oauth.ScopedProvider;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.locks.Lock;
import org.eclipse.jgit.api.FetchCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.InvalidRemoteException;
import org.eclipse.jgit.api.errors.TransportException;
import org.eclipse.jgit.errors.ConfigInvalidException;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.Constants;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.ProgressMonitor;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.revwalk.filter.RevFilter;
import org.eclipse.jgit.transport.RefSpec;
import org.kohsuke.github.GHPullRequest;
import org.kohsuke.github.GHRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PullRequestImportJob implements GitJob, ProgressMonitor {

  public interface Factory {
    PullRequestImportJob create(
        @Assisted("index") int jobIndex,
        @Assisted("organisation") String organisation,
        @Assisted("name") String repository,
        @Assisted int pullRequestId);
  }

  private static final Logger LOG = LoggerFactory.getLogger(PullRequestImportJob.class);

  private static final String TOPIC_FORMAT = "GitHub #%d";

  /**
   * Serializes the imports into the same project, so that concurrent imports of a pull request
   * cannot both create a change for it.
   */
  private static final Striped<Lock> IMPORT_LOCKS = Striped.lock(16);

  private final GitHubRepository ghRepository;
  private final GitHubLogin ghLogin;
  private final String organisation;
  private final String repoName;
  private final int prId;
  private final GitRepositoryManager repoMgr;
  private final AuthConfig authConfig;
  private final int jobIndex;
  private final ExternalIds externalIds;
  private PullRequestCreateChange createChange;
  private Optional<Project> project;
  private GitJobStatus status;
  private boolean cancelRequested;
  private AccountImporter accountImporter;

  @Inject
  public PullRequestImportJob(
      GitRepositoryManager repoMgr,
      PullRequestCreateChange createChange,
      ProjectCache projectCache,
      AccountImporter accountImporter,
      GitHubRepository.Factory gitHubRepoFactory,
      ScopedProvider<GitHubLogin> ghLoginProvider,
      ExternalIds externalIds,
      AuthConfig authConfig,
      @Assisted("index") int jobIndex,
      @Assisted("organisation") String organisation,
      @Assisted("name") String repoName,
      @Assisted int pullRequestId) {
    this.authConfig = authConfig;
    this.jobIndex = jobIndex;
    this.repoMgr = repoMgr;
    this.ghLogin = ghLoginProvider.get();
    this.organisation = organisation;
    this.repoName = repoName;
    this.prId = pullRequestId;
    this.createChange = createChange;
    this.project = fetchGerritProject(projectCache, organisation, repoName);
    this.ghRepository = gitHubRepoFactory.create(organisation, repoName);
    this.status = new GitJobStatus(jobIndex);
    this.accountImporter = accountImporter;
    this.externalIds = externalIds;
  }

  private Optional<Project> fetchGerritProject(
      ProjectCache projectCache, String fetchOrganisation, String fetchRepoName) {
    NameKey projectNameKey = Project.NameKey.parse(fetchOrganisation + "/" + fetchRepoName);
    return projectCache.get(projectNameKey).map(ProjectState::getProject);
  }

  @Override
  public void run() {
    try {
      status.update(GitJobStatus.Code.SYNC);
      exitWhenCancelled();
      GHPullRequest pr = fetchGitHubPullRequestInfo();

      exitWhenCancelled();
      Project.NameKey projectName = Project.nameKey(organisation + "/" + repoName);
      Lock importLock = IMPORT_LOCKS.get(projectName);
      importLock.lockInterruptibly();
      try (Repository gitRepo = repoMgr.openRepository(projectName)) {
        Id changeId = importPullRequest(pr, gitRepo);
        status.update(
            GitJobStatus.Code.COMPLETE, "Imported", "PullRequest imported as Change " + changeId);
      } finally {
        importLock.unlock();
      }
    } catch (JobCancelledException e) {
      status.update(GitJobStatus.Code.CANCELLED);
    } catch (Throwable e) {
      LOG.error(
          "Pull request "
              + prId
              + " into repository "
              + organisation
              + "/"
              + repoName
              + " was failed",
          e);
      status.update(GitJobStatus.Code.FAILED, "Failed", e.getLocalizedMessage());
    }
  }

  /** Where the squashed commit of a pull request goes. */
  private record SquashBase(String branch, RevCommit parent) {}

  private Id importPullRequest(GHPullRequest pr, Repository gitRepo) throws Exception {
    exitWhenCancelled();
    ObjectId prHeadObjectId = fetchGitHubPullRequest(gitRepo, pr);

    exitWhenCancelled();
    return addPullRequestToChange(pr, gitRepo, prHeadObjectId);
  }

  private Id addPullRequestToChange(GHPullRequest pr, Repository gitRepo, ObjectId prHeadObjectId)
      throws Exception {
    Project gerritProject =
        project.orElseThrow(
            () ->
                new InvalidChangeOperationException(
                    "Project " + organisation + "/" + repoName + " does not exist"));

    status.update(Code.SYNC, "Squashing", "Squashing PullRequest into a single commit");
    try (RevWalk walk = new RevWalk(gitRepo);
        ObjectInserter inserter = gitRepo.newObjectInserter()) {
      RevCommit prHead = walk.parseCommit(prHeadObjectId);
      SquashBase base = findSquashBase(pr, gitRepo, walk, prHead);

      GitHubUser gitHubUser = GitHubUser.from(pr.getUser(), prHead.getAuthorIdent());
      Account.Id pullRequestOwner = getOrRegisterAccount(gitHubUser);

      PersonIdent author =
          new PersonIdent(
              gitHubUser.name, gitHubUser.email, pr.getCreatedAt().toInstant(), ZoneOffset.UTC);
      CommitBuilder squash = new CommitBuilder();
      squash.setTreeId(prHead.getTree());
      squash.setParentId(base.parent());
      squash.setAuthor(author);
      squash.setCommitter(new PersonIdent(author, Instant.now()));
      squash.setMessage(getCommitMessage(pr));
      ObjectId squashObjectId = inserter.insert(squash);
      inserter.flush();

      status.update(Code.SYNC, "Inserting", "Inserting PullRequest into Gerrit");
      return createChange.addCommitToChange(
          gerritProject,
          gitRepo,
          base.branch(),
          pullRequestOwner,
          walk.parseCommit(squashObjectId),
          getChangeMessage(pr, prHead),
          String.format(TOPIC_FORMAT, Integer.valueOf(pr.getNumber())));
    }
  }

  private SquashBase findSquashBase(
      GHPullRequest pr, Repository gitRepo, RevWalk walk, RevCommit prHead)
      throws IOException, InvalidChangeOperationException {
    String destinationBranch = REFS_HEADS + pr.getBase().getRef();
    Ref destinationRef = gitRepo.exactRef(destinationBranch);
    if (destinationRef == null) {
      throw new InvalidChangeOperationException("Branch " + destinationBranch + " does not exist");
    }

    RevCommit mergeBase =
        findMergeBase(gitRepo, prHead, walk.parseCommit(destinationRef.getObjectId()));
    if (mergeBase.equals(prHead)) {
      throw new InvalidChangeOperationException(
          "PullRequest is already merged into " + destinationBranch);
    }
    return new SquashBase(destinationBranch, walk.parseCommit(mergeBase));
  }

  private static RevCommit findMergeBase(Repository gitRepo, RevCommit a, RevCommit b)
      throws IOException, InvalidChangeOperationException {
    try (RevWalk walk = new RevWalk(gitRepo)) {
      walk.setRevFilter(RevFilter.MERGE_BASE);
      walk.markStart(walk.parseCommit(a));
      walk.markStart(walk.parseCommit(b));
      RevCommit mergeBase = walk.next();
      if (mergeBase == null) {
        throw new InvalidChangeOperationException(
            "PullRequest has no common history with the destination branch");
      }
      return mergeBase;
    }
  }

  private com.google.gerrit.entities.Account.Id getOrRegisterAccount(GitHubUser author)
      throws BadRequestException,
          ResourceConflictException,
          UnprocessableEntityException,
          IOException,
          ConfigInvalidException {
    return getOrRegisterAccount(author.login, author.name, author.email);
  }

  private com.google.gerrit.entities.Account.Id getOrRegisterAccount(
      String login, String name, String email)
      throws BadRequestException,
          ResourceConflictException,
          UnprocessableEntityException,
          IOException,
          ConfigInvalidException {
    Optional<ExternalId> gerritId = externalIdByScheme(ExternalId.SCHEME_GERRIT, login);
    if (gerritId.isPresent()) {
      return gerritId.get().accountId();
    }
    return accountImporter.importAccount(login, name, email);
  }

  private Optional<ExternalId> externalIdByScheme(String scheme, String id) {
    try {
      return externalIds.get(
          ExternalId.Key.create(scheme, id, authConfig.isUserNameCaseInsensitive()));
    } catch (IOException e) {
      LOG.error("Unable to get external id for " + scheme + ":" + id, e);
      return Optional.empty();
    }
  }

  private String getCommitMessage(GHPullRequest pr) {
    StringBuilder message = new StringBuilder(pr.getTitle().strip()).append("\n\n");
    String body = Strings.nullToEmpty(pr.getBody()).replace("\r\n", "\n").strip();
    if (!body.isEmpty()) {
      message.append(body).append("\n\n");
    }
    return message
        .append("GitHub-Pull-Request: ")
        .append(pr.getHtmlUrl())
        .append("\n")
        .append("Change-Id: ")
        .append(getChangeKey(pr))
        .append("\n")
        .toString();
  }

  /**
   * Derives the Change-Id of a pull request from its GitHub ID, which is stable across pushes to
   * the pull request and renames of the repository, so that every import of the pull request ends
   * up in the same change.
   */
  private static Change.Key getChangeKey(GHPullRequest pr) {
    try (ObjectInserter.Formatter formatter = new ObjectInserter.Formatter()) {
      return Change.key(
          "I"
              + formatter
                  .idFor(Constants.OBJ_BLOB, Constants.encode("GitHub pull request " + pr.getId()))
                  .name());
    }
  }

  private String getChangeMessage(GHPullRequest pr, RevCommit prHead) {
    return "Imported GitHub Pull Request " + pr.getHtmlUrl() + " at " + prHead.name();
  }

  private void exitWhenCancelled() throws JobCancelledException {
    if (cancelRequested) {
      throw new JobCancelledException();
    }
  }

  private ObjectId fetchGitHubPullRequest(Repository gitRepo, GHPullRequest pr)
      throws GitAPIException, InvalidRemoteException, TransportException, IOException {
    status.update(Code.SYNC, "Fetching", "Fetching PullRequests from GitHub");

    String prRef = "refs/pull/" + pr.getNumber() + "/head";
    try (Git git = Git.wrap(gitRepo)) {
      FetchCommand fetch = git.fetch();
      fetch.setRemote(ghRepository.getCloneUrl());
      fetch.setRefSpecs(new RefSpec("+" + prRef + ":refs/remotes/origin/pr/" + pr.getNumber()));
      fetch.setProgressMonitor(this);
      fetch.setCredentialsProvider(ghRepository.getCredentialsProvider());
      Ref prHead = fetch.call().getAdvertisedRef(prRef);
      if (prHead == null) {
        throw new IOException("GitHub did not advertise " + prRef);
      }
      return prHead.getObjectId();
    }
  }

  private GHPullRequest fetchGitHubPullRequestInfo() throws IOException {
    status.update(Code.SYNC, "Fetch GitHub", "Getting PullRequest info");
    GHPullRequest pr = getGHRepository().getPullRequest(prId);
    return pr;
  }

  @Override
  public GitJobStatus getStatus() {
    return status;
  }

  @Override
  public int getIndex() {
    return jobIndex;
  }

  @Override
  public String getOrganisation() {
    return organisation;
  }

  public GHRepository getGHRepository() throws IOException {
    if (ghLogin.getMyself().getLogin().equals(organisation)) {
      return ghLogin.getMyself().getRepository(repoName);
    }
    return ghLogin.getHub().getOrganization(organisation).getRepository(repoName);
  }

  @Override
  public void cancel() {
    cancelRequested = true;
  }

  @Override
  public String getRepository() {
    return repoName;
  }

  @Override
  public void beginTask(String taskName, int numSteps) {
    status.update(Code.SYNC, taskName, taskName + " ...");
  }

  @Override
  public void endTask() {}

  @Override
  public boolean isCancelled() {
    return cancelRequested;
  }

  @Override
  public void start(int tot) {}

  @Override
  public void update(int progress) {}

  @Override
  public void showDuration(boolean enabled) {}
}
