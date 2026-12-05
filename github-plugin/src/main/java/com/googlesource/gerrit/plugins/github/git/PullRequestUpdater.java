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

import com.google.common.base.Strings;
import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.common.ChangeInfo;
import com.google.gerrit.extensions.events.ChangeAbandonedListener;
import com.google.gerrit.extensions.events.ChangeMergedListener;
import com.google.gerrit.extensions.events.ChangeRestoredListener;
import com.google.gerrit.extensions.registration.DynamicItem;
import com.google.gerrit.server.config.UrlFormatter;
import com.google.gerrit.server.git.GitRepositoryManager;
import com.google.gerrit.server.git.WorkQueue;
import com.google.gerrit.server.notedb.ChangeNotes;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.app.GitHubApp;
import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevWalk;
import org.kohsuke.github.GHIssueState;
import org.kohsuke.github.GHPullRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Updates the pull requests that changes were imported from when the changes are updated in Gerrit.
 *
 * <p>A change is only considered imported from a pull request if the footer of its current patch
 * set links to the pull request, and if its Change-Id is the one derived from the pull request.
 * Anything else leaves pull requests alone.
 */
@Singleton
public class PullRequestUpdater
    implements ChangeMergedListener, ChangeAbandonedListener, ChangeRestoredListener {
  private static final Logger LOG = LoggerFactory.getLogger(PullRequestUpdater.class);

  private static final Pattern PULL_REQUEST_FOOTER =
      Pattern.compile(
          "^" + PullRequestCommitMessage.PULL_REQUEST_FOOTER + ": (\\S+)$", Pattern.MULTILINE);
  private static final Pattern PULL_REQUEST_NUMBER = Pattern.compile("/pull/(\\d+)$");

  /** An update of the pull request of a change. */
  private interface Update {
    void apply(GHPullRequest pr, String changeReference) throws IOException;
  }

  private final GitHubApp gitHubApp;
  private final GitRepositoryManager repoManager;
  private final ChangeNotes.Factory changeNotesFactory;
  private final DynamicItem<UrlFormatter> urlFormatter;
  private final WorkQueue workQueue;

  @Inject
  PullRequestUpdater(
      GitHubApp gitHubApp,
      GitRepositoryManager repoManager,
      ChangeNotes.Factory changeNotesFactory,
      DynamicItem<UrlFormatter> urlFormatter,
      WorkQueue workQueue) {
    this.gitHubApp = gitHubApp;
    this.repoManager = repoManager;
    this.changeNotesFactory = changeNotesFactory;
    this.urlFormatter = urlFormatter;
    this.workQueue = workQueue;
  }

  @Override
  public void onChangeMerged(ChangeMergedListener.Event event) {
    ChangeInfo change = event.getChange();
    String newRevision = event.getNewRevisionId();
    updateLater(
        change,
        (pr, changeReference) -> {
          if (pr.getState() != GHIssueState.OPEN) {
            return;
          }
          pr.close();
          pr.comment(
              "This pull request was merged into `"
                  + change.branch
                  + "` as "
                  + newRevision
                  + " through "
                  + changeReference
                  + ".");
        });
  }

  @Override
  public void onChangeAbandoned(ChangeAbandonedListener.Event event) {
    String reason = Strings.nullToEmpty(event.getReason()).strip();
    updateLater(
        event.getChange(),
        (pr, changeReference) -> {
          if (pr.getState() != GHIssueState.OPEN) {
            return;
          }
          pr.close();
          pr.comment(
              "This pull request was closed as its change was abandoned: "
                  + changeReference
                  + (reason.isEmpty() ? "" : "\n\n" + reason));
        });
  }

  @Override
  public void onChangeRestored(ChangeRestoredListener.Event event) {
    updateLater(
        event.getChange(),
        (pr, changeReference) -> {
          if (pr.getState() != GHIssueState.CLOSED || pr.isMerged()) {
            return;
          }
          pr.reopen();
          pr.comment(
              "This pull request was reopened as its change was restored: " + changeReference);
        });
  }

  /**
   * Updates the pull request of a change in the background, so that GitHub does not hold up Gerrit.
   */
  private void updateLater(ChangeInfo change, Update update) {
    Project.NameKey project = Project.nameKey(change.project);
    Change.Id changeId = Change.id(change._number);
    @SuppressWarnings("unused")
    Future<?> possiblyIgnoredError =
        workQueue
            .getDefaultQueue()
            .submit(
                () -> {
                  try {
                    Optional<GHPullRequest> pr = findPullRequest(project, changeId);
                    if (pr.isPresent()) {
                      update.apply(
                          pr.get(),
                          urlFormatter
                              .get()
                              .getChangeViewUrl(project, changeId)
                              .orElse("change " + changeId));
                    }
                  } catch (Exception e) {
                    LOG.error("Cannot update the pull request of change {}", changeId, e);
                  }
                });
  }

  private Optional<GHPullRequest> findPullRequest(Project.NameKey project, Change.Id changeId)
      throws IOException {
    ChangeNotes notes = changeNotesFactory.createChecked(project, changeId);
    String message;
    try (Repository repo = repoManager.openRepository(project);
        RevWalk revWalk = new RevWalk(repo)) {
      message = revWalk.parseCommit(notes.getCurrentPatchSet().commitId()).getFullMessage();
    }

    String pullRequestUrl = null;
    Matcher footer = PULL_REQUEST_FOOTER.matcher(message);
    while (footer.find()) {
      pullRequestUrl = footer.group(1);
    }
    if (pullRequestUrl == null) {
      return Optional.empty();
    }
    Matcher number = PULL_REQUEST_NUMBER.matcher(pullRequestUrl);
    if (!number.find()) {
      LOG.warn("Change {} links to {}, which is not a pull request", changeId, pullRequestUrl);
      return Optional.empty();
    }

    GHPullRequest pr =
        gitHubApp.getRepository(project.get()).getPullRequest(Integer.parseInt(number.group(1)));
    if (!pr.getHtmlUrl().toString().equals(pullRequestUrl)
        || !PullRequestChangeKey.of(pr).equals(notes.getChange().getKey())) {
      LOG.warn(
          "Change {} does not match the pull request it links to, {}", changeId, pullRequestUrl);
      return Optional.empty();
    }
    return Optional.of(pr);
  }
}
