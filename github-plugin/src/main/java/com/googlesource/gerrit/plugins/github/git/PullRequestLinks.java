// Copyright (C) 2026 The Android Open Source Project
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

import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.Project;
import com.google.gerrit.server.git.GitRepositoryManager;
import com.google.gerrit.server.notedb.ChangeNotes;
import com.google.gerrit.server.query.change.ChangeData;
import com.google.gerrit.server.query.change.InternalChangeQuery;
import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.app.GitHubApp;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevWalk;
import org.kohsuke.github.GHPullRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The links between pull requests and the changes they are imported as. */
@Singleton
public class PullRequestLinks {
  private static final Logger LOG = LoggerFactory.getLogger(PullRequestLinks.class);

  private static final Pattern PULL_REQUEST_NUMBER = Pattern.compile("/pull/(\\d+)$");

  private final GitHubApp gitHubApp;
  private final GitRepositoryManager repoManager;
  private final ChangeNotes.Factory changeNotesFactory;
  private final Provider<InternalChangeQuery> queryProvider;

  @Inject
  PullRequestLinks(
      GitHubApp gitHubApp,
      GitRepositoryManager repoManager,
      ChangeNotes.Factory changeNotesFactory,
      Provider<InternalChangeQuery> queryProvider) {
    this.gitHubApp = gitHubApp;
    this.repoManager = repoManager;
    this.changeNotesFactory = changeNotesFactory;
    this.queryProvider = queryProvider;
  }

  /** Returns the change that a pull request is imported as in a project, if it was imported. */
  public Optional<Change.Id> changeOf(Project.NameKey project, GHPullRequest pr) {
    return queryProvider.get().byKey(PullRequestChangeKey.of(pr)).stream()
        .filter(change -> change.project().equals(project))
        .map(ChangeData::getId)
        .findFirst();
  }

  /**
   * Returns the URL of the pull request that the change with the given key in a project is imported
   * from, read from the change alone without asking GitHub, if such a change exists and links to
   * one.
   */
  public Optional<String> importedPullRequestUrlOf(Project.NameKey project, Change.Key key)
      throws IOException {
    for (ChangeData change : queryProvider.get().byKey(key)) {
      if (!change.project().equals(project)) {
        continue;
      }
      Optional<String> url = pullRequestUrlOf(project, change.getId());
      if (url.isPresent()) {
        return url;
      }
    }
    return Optional.empty();
  }

  /**
   * Returns the URL of the pull request that a change links to through the GitHub-Pull-Request
   * footer of its current patch set, if any.
   */
  public Optional<String> pullRequestUrlOf(Project.NameKey project, Change.Id changeId)
      throws IOException {
    ChangeNotes notes = changeNotesFactory.createChecked(project, changeId);
    List<String> footers;
    try (Repository repo = repoManager.openRepository(project);
        RevWalk revWalk = new RevWalk(repo)) {
      footers =
          revWalk
              .parseCommit(notes.getCurrentPatchSet().commitId())
              .getFooterLines(PullRequestCommitMessage.PULL_REQUEST_FOOTER);
    }
    if (footers.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(footers.get(footers.size() - 1).strip());
  }

  /**
   * Returns the pull request of a change, as found through the GitHub-Pull-Request footer of its
   * current patch set, if the change is the one the pull request is imported as.
   */
  public Optional<GHPullRequest> pullRequestOf(Project.NameKey project, Change.Id changeId)
      throws IOException {
    Optional<String> link = pullRequestUrlOf(project, changeId);
    if (link.isEmpty()) {
      return Optional.empty();
    }
    String pullRequestUrl = link.get();
    Matcher number = PULL_REQUEST_NUMBER.matcher(pullRequestUrl);
    if (!number.find()) {
      LOG.warn("Change {} links to {}, which is not a pull request", changeId, pullRequestUrl);
      return Optional.empty();
    }

    GHPullRequest pr =
        gitHubApp.getRepository(project.get()).getPullRequest(Integer.parseInt(number.group(1)));
    Change.Key changeKey = changeNotesFactory.createChecked(project, changeId).getChange().getKey();
    if (!pr.getHtmlUrl().toString().equals(pullRequestUrl)
        || !PullRequestChangeKey.of(pr).equals(changeKey)) {
      LOG.warn(
          "Change {} does not match the pull request it links to, {}", changeId, pullRequestUrl);
      return Optional.empty();
    }
    return Optional.of(pr);
  }
}
