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

package com.googlesource.gerrit.plugins.github.ci;

import com.google.common.annotations.VisibleForTesting;
import com.google.gerrit.common.Nullable;
import com.google.gerrit.entities.Account;
import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.PatchSet;
import com.google.gerrit.entities.Project;
import com.google.gerrit.entities.RefNames;
import com.google.gerrit.extensions.api.GerritApi;
import com.google.gerrit.extensions.api.changes.NotifyHandling;
import com.google.gerrit.extensions.api.changes.ReviewInput;
import com.google.gerrit.extensions.client.ChangeStatus;
import com.google.gerrit.extensions.common.AccountInfo;
import com.google.gerrit.extensions.common.ApprovalInfo;
import com.google.gerrit.extensions.common.ChangeInfo;
import com.google.gerrit.extensions.events.ChangeAbandonedListener;
import com.google.gerrit.extensions.events.ChangeEvent;
import com.google.gerrit.extensions.events.ChangeMergedListener;
import com.google.gerrit.extensions.events.CommentAddedListener;
import com.google.gerrit.extensions.events.PrivateStateChangedListener;
import com.google.gerrit.extensions.events.RevisionCreatedListener;
import com.google.gerrit.extensions.events.RevisionEvent;
import com.google.gerrit.extensions.events.WorkInProgressStateChangedListener;
import com.google.gerrit.extensions.restapi.RestApiException;
import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.git.WorkQueue;
import com.google.gerrit.server.util.ManualRequestContext;
import com.google.gerrit.server.util.OneOffRequestContext;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.BotMessages;
import com.googlesource.gerrit.plugins.github.app.GitHubAppAccount;
import java.io.IOException;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pushes patch sets to the GitHub repository of their project for GitHub Actions to run on them,
 * and deletes their branches once they are replaced or their change is closed.
 *
 * <p>A patch set is pushed when it is uploaded if its uploader is in the trusted group of the
 * project, or else when a member of the group votes the trigger vote on it, since the workflows run
 * with access to the runners, caches and secrets of the repository. A patch set that someone
 * outside the group uploaded or owns is not pushed at all if it changes a manual path, as it could
 * rewrite the workflows to run anything with the token of the repository. Private and work in
 * progress changes are never pushed, as the repository can be public.
 */
@Singleton
public class CiTrigger
    implements RevisionCreatedListener,
        CommentAddedListener,
        ChangeAbandonedListener,
        ChangeMergedListener,
        WorkInProgressStateChangedListener,
        PrivateStateChangedListener {
  private static final Logger LOG = LoggerFactory.getLogger(CiTrigger.class);

  /** Work on the repository of a project. */
  private interface Task {
    void run(CiConfig ci) throws Exception;
  }

  private final CiConfig.Loader ciConfigs;
  private final CiRepository ciRepository;
  private final IdentifiedUser.GenericFactory userFactory;
  private final GitHubAppAccount appAccount;
  private final WorkQueue workQueue;
  private final OneOffRequestContext requestContext;
  private final GerritApi gerritApi;

  @Inject
  CiTrigger(
      CiConfig.Loader ciConfigs,
      CiRepository ciRepository,
      IdentifiedUser.GenericFactory userFactory,
      GitHubAppAccount appAccount,
      WorkQueue workQueue,
      OneOffRequestContext requestContext,
      GerritApi gerritApi) {
    this.ciConfigs = ciConfigs;
    this.ciRepository = ciRepository;
    this.userFactory = userFactory;
    this.appAccount = appAccount;
    this.workQueue = workQueue;
    this.requestContext = requestContext;
    this.gerritApi = gerritApi;
  }

  @Override
  public void onRevisionCreated(RevisionCreatedListener.Event event) {
    pushIfTrustedLater(event, true);
  }

  @Override
  public void onWorkInProgressStateChanged(WorkInProgressStateChangedListener.Event event) {
    pushIfTrustedLater(event, false);
  }

  @Override
  public void onPrivateStateChanged(PrivateStateChangedListener.Event event) {
    if (Boolean.TRUE.equals(event.getChange().isPrivate)) {
      deleteBranchesLater(event);
    } else {
      pushIfTrustedLater(event, false);
    }
  }

  @Override
  public void onCommentAdded(CommentAddedListener.Event event) {
    if (isApp(event.getWho())) {
      return;
    }
    ChangeInfo change = event.getChange();
    Project.NameKey project = Project.nameKey(change.project);
    Optional<CiConfig> ci = ciConfigs.of(project);
    if (ci.isEmpty() || !isOpen(change)) {
      return;
    }

    if (raisedToTrigger(ci.get(), event.getOldApprovals(), event.getApprovals())
        && isTrusted(ci.get(), event.getWho())
        && !isTrusted(ci.get(), event.getRevision().uploader)) {
      PatchSet.Id patchSet = patchSetOf(change, event.getRevision()._number);
      runLater(project, ci.get(), patchSet, c -> pushUnlessManual(project, change, c, patchSet));
    }
  }

  @Override
  public void onChangeAbandoned(ChangeAbandonedListener.Event event) {
    deleteBranchesLater(event);
  }

  @Override
  public void onChangeMerged(ChangeMergedListener.Event event) {
    deleteBranchesLater(event);
  }

  /**
   * Returns whether a review raised its author's vote on the trigger label from below the trigger
   * vote to it or above. Gerrit reports a label that the review did not change with a null old
   * value, and a label without a previous vote with an old value of 0.
   */
  @VisibleForTesting
  static boolean raisedToTrigger(
      CiConfig ci,
      @Nullable Map<String, ApprovalInfo> oldApprovals,
      @Nullable Map<String, ApprovalInfo> approvals) {
    ApprovalInfo vote = approvals == null ? null : approvals.get(ci.triggerLabel());
    if (vote == null || vote.value == null || vote.value < ci.triggerVote()) {
      return false;
    }
    ApprovalInfo oldVote = oldApprovals == null ? null : oldApprovals.get(ci.triggerLabel());
    return oldVote != null && oldVote.value != null && oldVote.value < ci.triggerVote();
  }

  /**
   * Pushes the patch set of an event if its uploader is trusted.
   *
   * @param replaced whether the patch set replaces the earlier patch sets of its change, whose
   *     branches are deleted.
   */
  private void pushIfTrustedLater(RevisionEvent event, boolean replaced) {
    ChangeInfo change = event.getChange();
    Project.NameKey project = Project.nameKey(change.project);
    Optional<CiConfig> ci = ciConfigs.of(project);
    if (ci.isEmpty() || !isOpen(change)) {
      return;
    }
    PatchSet.Id patchSet = patchSetOf(change, event.getRevision()._number);
    AccountInfo uploader = event.getRevision().uploader;
    runLater(
        project,
        ci.get(),
        patchSet,
        c -> {
          if (isTrusted(c, uploader)) {
            // Rebasing a change in the web UI can make the member who rebased it its uploader.
            if (isTrusted(c, change.owner)) {
              ciRepository.pushPatchSet(project, c, patchSet);
            } else {
              pushUnlessManual(project, change, c, patchSet);
            }
          }
          if (replaced && patchSet.get() > 1) {
            ciRepository.deleteChangeBranches(c, patchSet.changeId(), patchSet.get());
          }
        });
  }

  /**
   * Pushes a patch set that someone outside the trusted group wrote, unless it changes a manual
   * path, which it is told instead.
   */
  private void pushUnlessManual(
      Project.NameKey project, ChangeInfo change, CiConfig ci, PatchSet.Id patchSet)
      throws IOException, RestApiException {
    Optional<String> manualPath =
        ci.manualPathOf(
            ciRepository.changedPaths(project, patchSet, RefNames.fullName(change.branch)));
    if (manualPath.isPresent()) {
      postAsApp(patchSet, String.format(BotMessages.CI_NOT_PUSHED, manualPath.get()));
    } else {
      ciRepository.pushPatchSet(project, ci, patchSet);
    }
  }

  private void postAsApp(PatchSet.Id patchSet, String message) throws RestApiException {
    ReviewInput review = new ReviewInput();
    review.tag = CiVerdicts.TAG;
    review.message = message;
    review.notify = NotifyHandling.NONE;
    try (ManualRequestContext ctx = requestContext.openAs(appAccount.getId())) {
      gerritApi.changes().id(patchSet.changeId().get()).revision(patchSet.get()).review(review);
    }
  }

  private void deleteBranchesLater(ChangeEvent event) {
    ChangeInfo change = event.getChange();
    Project.NameKey project = Project.nameKey(change.project);
    Optional<CiConfig> ci = ciConfigs.of(project);
    if (ci.isEmpty()) {
      return;
    }
    Change.Id id = Change.id(change._number);
    runLater(
        project, ci.get(), id, c -> ciRepository.deleteChangeBranches(c, id, Integer.MAX_VALUE));
  }

  private static boolean isOpen(ChangeInfo change) {
    return change.status == ChangeStatus.NEW
        && !Boolean.TRUE.equals(change.isPrivate)
        && !Boolean.TRUE.equals(change.workInProgress);
  }

  private static PatchSet.Id patchSetOf(ChangeInfo change, int patchSet) {
    return PatchSet.id(Change.id(change._number), patchSet);
  }

  private boolean isTrusted(CiConfig ci, @Nullable AccountInfo account) {
    return account != null
        && account._accountId != null
        && ci.trustedGroup().isPresent()
        && userFactory
            .create(Account.id(account._accountId))
            .getEffectiveGroups()
            .contains(ci.trustedGroup().get().getUUID());
  }

  private boolean isApp(@Nullable AccountInfo account) {
    try {
      return account != null
          && account._accountId != null
          && appAccount.getId().get() == account._accountId;
    } catch (IllegalStateException e) {
      return false;
    }
  }

  private void runLater(Project.NameKey project, CiConfig ci, Object what, Task task) {
    @SuppressWarnings("unused")
    Future<?> possiblyIgnoredError =
        workQueue
            .getDefaultQueue()
            .submit(
                () -> {
                  try {
                    task.run(ci);
                  } catch (Exception e) {
                    LOG.error("Cannot update {} of {} on {}", what, project, ci.repository(), e);
                  }
                });
  }
}
