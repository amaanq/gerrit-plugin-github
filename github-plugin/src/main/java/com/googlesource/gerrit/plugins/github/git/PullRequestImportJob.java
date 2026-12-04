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

import com.google.common.util.concurrent.Striped;
import com.google.gerrit.entities.Account;
import com.google.gerrit.entities.Change.Id;
import com.google.gerrit.entities.PatchSet;
import com.google.gerrit.entities.Project;
import com.google.gerrit.entities.Project.NameKey;
import com.google.gerrit.extensions.registration.DynamicItem;
import com.google.gerrit.extensions.restapi.BadRequestException;
import com.google.gerrit.extensions.restapi.ResourceConflictException;
import com.google.gerrit.extensions.restapi.UnprocessableEntityException;
import com.google.gerrit.server.account.AccountImporter;
import com.google.gerrit.server.account.externalids.ExternalId;
import com.google.gerrit.server.account.externalids.ExternalIds;
import com.google.gerrit.server.config.AuthConfig;
import com.google.gerrit.server.config.UrlFormatter;
import com.google.gerrit.server.git.GitRepositoryManager;
import com.google.gerrit.server.git.GroupCollector;
import com.google.gerrit.server.notedb.ChangeNotes;
import com.google.gerrit.server.project.InvalidChangeOperationException;
import com.google.gerrit.server.project.ProjectCache;
import com.google.gerrit.server.project.ProjectState;
import com.google.gerrit.server.query.change.ChangeData;
import com.google.gerrit.server.query.change.InternalChangeQuery;
import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.assistedinject.Assisted;
import com.googlesource.gerrit.plugins.github.git.GitJobStatus.Code;
import com.googlesource.gerrit.plugins.github.oauth.GitHubLogin;
import com.googlesource.gerrit.plugins.github.oauth.ScopedProvider;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.locks.Lock;
import org.eclipse.jgit.api.FetchCommand;
import org.eclipse.jgit.api.Git;
import org.eclipse.jgit.api.errors.GitAPIException;
import org.eclipse.jgit.api.errors.InvalidRemoteException;
import org.eclipse.jgit.api.errors.TransportException;
import org.eclipse.jgit.errors.ConfigInvalidException;
import org.eclipse.jgit.lib.CommitBuilder;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.ObjectInserter;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.lib.ProgressMonitor;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevSort;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.revwalk.filter.RevFilter;
import org.eclipse.jgit.transport.RefSpec;
import org.kohsuke.github.GHIssueState;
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
  private final ChangeNotes.Factory changeNotesFactory;
  private final GitHubBot gitHubBot;
  private final DynamicItem<UrlFormatter> urlFormatter;
  private final Provider<InternalChangeQuery> queryProvider;
  private PullRequestCreateChange createChange;
  private Optional<Project> project;
  private GitJobStatus status;
  private boolean cancelRequested;
  private final Set<Integer> importing = new HashSet<>();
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
      ChangeNotes.Factory changeNotesFactory,
      GitHubBot gitHubBot,
      DynamicItem<UrlFormatter> urlFormatter,
      Provider<InternalChangeQuery> queryProvider,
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
    this.changeNotesFactory = changeNotesFactory;
    this.gitHubBot = gitHubBot;
    this.urlFormatter = urlFormatter;
    this.queryProvider = queryProvider;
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
        if (pr.getState() == GHIssueState.CLOSED) {
          closePullRequest(pr, projectName);
        } else {
          Id changeId = importPullRequest(pr, gitRepo).changeId();
          status.update(
              GitJobStatus.Code.COMPLETE, "Imported", "PullRequest imported as Change " + changeId);
        }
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

  /**
   * Abandons the changes of a closed pull request, unless the pull request was merged on GitHub, in
   * which case it is not up to the plugin to decide what to do with them.
   */
  private void closePullRequest(GHPullRequest pr, Project.NameKey projectName) throws Exception {
    if (pr.isMerged()) {
      LOG.warn("Pull request {} was merged on GitHub: leaving its changes alone", pr.getHtmlUrl());
      status.update(GitJobStatus.Code.COMPLETE, "Merged", "PullRequest was merged on GitHub");
      return;
    }
    List<Id> changeIds =
        createChange.abandonChanges(
            projectName, PullRequestChangeKey.of(pr), "GitHub Pull Request closed");
    status.update(
        GitJobStatus.Code.COMPLETE, "Closed", "PullRequest closed: abandoned Changes " + changeIds);
  }

  /** A pull request imported as a change, along with the pull request head it was imported at. */
  private record ImportedPullRequest(Id changeId, ObjectId head) {}

  /**
   * Where the squashed commit of a pull request goes.
   *
   * @param pullRequestBase the commit that the pull request branches off from, which is the parent
   *     of the squashed commit unless the pull request is stacked on another one.
   * @param groups the patch set groups of the squashed commit, or empty if the squashed commit
   *     starts a group of its own.
   */
  private record SquashBase(
      String branch, RevCommit parent, RevCommit pullRequestBase, List<String> groups) {}

  private ImportedPullRequest importPullRequest(GHPullRequest pr, Repository gitRepo)
      throws Exception {
    if (!importing.add(pr.getNumber())) {
      throw new InvalidChangeOperationException(
          "PullRequest #" + pr.getNumber() + " is stacked on top of itself");
    }

    exitWhenCancelled();
    ObjectId prHeadObjectId = fetchGitHubPullRequest(gitRepo, pr);

    exitWhenCancelled();
    PullRequestCreateChange.Result result = addPullRequestToChange(pr, gitRepo, prHeadObjectId);
    if (result.outcome() == PullRequestCreateChange.Outcome.CREATED) {
      commentChangeUrl(pr, result.changeId());
    }
    return new ImportedPullRequest(result.changeId(), prHeadObjectId);
  }

  /** Tells the pull request where it is reviewed, failing silently as the import succeeded. */
  private void commentChangeUrl(GHPullRequest pr, Id changeId) {
    Project.NameKey projectName = Project.nameKey(organisation + "/" + repoName);
    Optional<String> changeUrl = urlFormatter.get().getChangeViewUrl(projectName, changeId);
    if (changeUrl.isEmpty()) {
      LOG.warn("Cannot link pull request {} to change {}: no web URL", pr.getHtmlUrl(), changeId);
      return;
    }
    try {
      Optional<GHPullRequest> botPr = gitHubBot.getPullRequest(projectName, pr.getNumber());
      if (botPr.isPresent()) {
        botPr
            .get()
            .comment(
                "This pull request is reviewed on Gerrit: "
                    + changeUrl.get()
                    + "\n\nPushing to this pull request adds new patch sets to the change.");
      }
    } catch (IOException e) {
      LOG.warn("Cannot link pull request {} to change {}", pr.getHtmlUrl(), changeId, e);
    }
  }

  private PullRequestCreateChange.Result addPullRequestToChange(
      GHPullRequest pr, Repository gitRepo, ObjectId prHeadObjectId) throws Exception {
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
      squash.setMessage(
          PullRequestCommitMessage.format(
              pr.getTitle(),
              pr.getBody(),
              author,
              listCommits(gitRepo, prHead, base.pullRequestBase()),
              pr.getHtmlUrl().toString(),
              PullRequestChangeKey.of(pr)));
      ObjectId squashObjectId = inserter.insert(squash);
      inserter.flush();
      List<String> groups =
          base.groups().isEmpty() ? GroupCollector.getDefaultGroups(squashObjectId) : base.groups();

      status.update(Code.SYNC, "Inserting", "Inserting PullRequest into Gerrit");
      return createChange.addCommitToChange(
          gerritProject,
          gitRepo,
          base.branch(),
          pullRequestOwner,
          walk.parseCommit(squashObjectId),
          getChangeMessage(pr, prHead),
          String.format(TOPIC_FORMAT, Integer.valueOf(pr.getNumber())),
          groups,
          pr.isDraft());
    }
  }

  private SquashBase findSquashBase(
      GHPullRequest pr, Repository gitRepo, RevWalk walk, RevCommit prHead) throws Exception {
    String destinationBranch = REFS_HEADS + pr.getBase().getRef();
    Ref destinationRef = gitRepo.exactRef(destinationBranch);
    if (destinationRef == null) {
      // Branches are only copied from GitHub when the repository is imported, so the base branch
      // of a pull request that Gerrit does not have may be the head branch of another one.
      Optional<GHPullRequest> stackedOn = findStackedOnPullRequest(pr);
      if (stackedOn.isPresent()) {
        return findStackedSquashBase(stackedOn.get(), gitRepo, walk, prHead);
      }
      throw new InvalidChangeOperationException("Branch " + destinationBranch + " does not exist");
    }

    RevCommit mergeBase =
        findMergeBase(gitRepo, prHead, walk.parseCommit(destinationRef.getObjectId()));
    if (mergeBase.equals(prHead)) {
      throw new InvalidChangeOperationException(
          "PullRequest is already merged into " + destinationBranch);
    }
    RevCommit pullRequestBase = walk.parseCommit(mergeBase);
    return new SquashBase(destinationBranch, pullRequestBase, pullRequestBase, List.of());
  }

  /**
   * Finds the pull request that a pull request is stacked on, that is, the pull request of the same
   * repository whose head branch is the base branch of the pull request.
   *
   * <p>The pull request below may already be closed, typically because its change was merged before
   * the pull request on top. If several pull requests had the base branch as their head branch, the
   * open one is preferred over the closed ones, and the last one closed over the others.
   */
  private Optional<GHPullRequest> findStackedOnPullRequest(GHPullRequest pr)
      throws IOException, InvalidChangeOperationException {
    GHRepository ghRepo = getGHRepository();
    List<GHPullRequest> stackedOn =
        ghRepo
            .queryPullRequests()
            .state(GHIssueState.ALL)
            .head(ghRepo.getOwnerName() + ":" + pr.getBase().getRef())
            .list()
            .toList()
            .stream()
            .filter(
                candidate ->
                    candidate.getHead().getRepository() != null
                        && candidate
                            .getHead()
                            .getRepository()
                            .getFullName()
                            .equals(ghRepo.getFullName()))
            .toList();
    List<GHPullRequest> open =
        stackedOn.stream().filter(candidate -> candidate.getState() == GHIssueState.OPEN).toList();
    if (open.size() > 1) {
      throw new InvalidChangeOperationException(
          "PullRequest is stacked on "
              + pr.getBase().getRef()
              + ", which is the head of several open PullRequests");
    }
    if (open.size() == 1) {
      return Optional.of(open.get(0));
    }
    return stackedOn.stream()
        .filter(candidate -> candidate.getClosedAt() != null)
        .max(Comparator.comparing(GHPullRequest::getClosedAt));
  }

  /**
   * Finds where a pull request stacked on another one goes: on top of the patch set of the change
   * of the other pull request that the pull request is based on, in the same relation chain.
   */
  private SquashBase findStackedSquashBase(
      GHPullRequest stackedOn, Repository gitRepo, RevWalk walk, RevCommit prHead)
      throws Exception {
    ImportedPullRequest parent =
        stackedOn.getState() == GHIssueState.OPEN
            ? importPullRequest(stackedOn, gitRepo)
            : findImportedPullRequest(stackedOn, gitRepo);
    ChangeNotes parentNotes =
        changeNotesFactory.createChecked(
            Project.nameKey(organisation + "/" + repoName), parent.changeId());

    RevCommit mergeBase = findMergeBase(gitRepo, prHead, walk.parseCommit(parent.head()));
    if (mergeBase.equals(prHead)) {
      throw new InvalidChangeOperationException(
          "PullRequest has no changes on top of PullRequest #" + stackedOn.getNumber());
    }

    // The squashed commit of every patch set of the other pull request has the tree of the
    // pull request head it was imported at, so the patch set that the pull request is based on is
    // the latest one that has the tree of the merge base.
    for (PatchSet patchSet : parentNotes.getPatchSets().descendingMap().values()) {
      RevCommit commit = walk.parseCommit(patchSet.commitId());
      if (commit.getTree().equals(mergeBase.getTree())) {
        return new SquashBase(
            parentNotes.getChange().getDest().branch(),
            commit,
            walk.parseCommit(mergeBase),
            patchSet.groups());
      }
    }
    throw new InvalidChangeOperationException(
        "PullRequest is based on a version of PullRequest #"
            + stackedOn.getNumber()
            + " that was never imported: rebase it on PullRequest #"
            + stackedOn.getNumber());
  }

  /**
   * Finds the change that a closed pull request was imported as, preferring a merged change if the
   * pull request was imported into several branches.
   */
  private ImportedPullRequest findImportedPullRequest(GHPullRequest pr, Repository gitRepo)
      throws Exception {
    ObjectId prHeadObjectId = fetchGitHubPullRequest(gitRepo, pr);
    Project.NameKey projectName = Project.nameKey(organisation + "/" + repoName);
    List<ChangeData> changes =
        queryProvider.get().byKey(PullRequestChangeKey.of(pr)).stream()
            .filter(cd -> cd.project().equals(projectName))
            .toList();
    ChangeData change =
        changes.stream()
            .filter(cd -> cd.change().isMerged())
            .findFirst()
            .or(() -> changes.stream().findFirst())
            .orElseThrow(
                () ->
                    new InvalidChangeOperationException(
                        "PullRequest #" + pr.getNumber() + " is closed and was never imported"));
    return new ImportedPullRequest(change.getId(), prHeadObjectId);
  }

  /** Lists the commits of a pull request, oldest first, leaving out merge commits. */
  private static List<PullRequestCommitMessage.Commit> listCommits(
      Repository gitRepo, RevCommit prHead, RevCommit pullRequestBase) throws IOException {
    try (RevWalk walk = new RevWalk(gitRepo)) {
      walk.setRevFilter(RevFilter.NO_MERGES);
      walk.sort(RevSort.TOPO);
      walk.sort(RevSort.REVERSE, true);
      walk.markStart(walk.parseCommit(prHead));
      walk.markUninteresting(walk.parseCommit(pullRequestBase));
      List<PullRequestCommitMessage.Commit> commits = new ArrayList<>();
      for (RevCommit commit : walk) {
        commits.add(
            new PullRequestCommitMessage.Commit(commit.getAuthorIdent(), commit.getFullMessage()));
      }
      return commits;
    }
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
