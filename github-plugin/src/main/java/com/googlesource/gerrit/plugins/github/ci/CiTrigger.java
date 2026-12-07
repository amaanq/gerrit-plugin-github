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
import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.git.WorkQueue;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Future;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pushes patch sets to the project's CI repository to run GitHub Actions, and cleans up their
 * branches when superseded or when the change is closed.
 *
 * <p>Patch sets uploaded by members of the configured trusted group are pushed automatically.
 * Other patch sets are pushed once a trusted member gives the configured trigger vote.
 *
 * <p>Only open, public, ready-for-review changes targeting {@code refs/heads/*} are pushed; private,
 * work-in-progress, and {@code refs/meta/config} changes are skipped.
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

  /** Background task operating on a project's CI repository. */
  private interface Task {
    void run() throws Exception;
  }

  private final CiConfig.Loader ciConfigs;
  private final CiRepository ciRepository;
  private final IdentifiedUser.GenericFactory userFactory;
  private final WorkQueue workQueue;

  @Inject
  CiTrigger(
      CiConfig.Loader ciConfigs,
      CiRepository ciRepository,
      IdentifiedUser.GenericFactory userFactory,
      WorkQueue workQueue) {
    this.ciConfigs = ciConfigs;
    this.ciRepository = ciRepository;
    this.userFactory = userFactory;
    this.workQueue = workQueue;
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
    ChangeInfo change = event.getChange();
    Project.NameKey project = Project.nameKey(change.project);
    Optional<CiConfig> ci = ciConfigs.of(project);
    if (ci.isEmpty() || !canPush(change)) {
      return;
    }

    if (raisedTo(
            ci.get().triggerLabel(),
            ci.get().triggerVote(),
            event.getOldApprovals(),
            event.getApprovals())
        && isTrusted(ci.get(), event.getWho())
        && !isTrusted(ci.get(), event.getRevision().uploader)) {
      PatchSet.Id patchSet = patchSetOf(change, event.getRevision()._number);
      runLater(
          project,
          ci.get(),
          patchSet,
          () -> ciRepository.pushPatchSet(project, ci.get(), patchSet));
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
   * Returns whether a review crossed {@code vote} on {@code label} from below. Gerrit reports
   * unchanged labels with a null old value, and previously unvoted labels with an old value of 0.
   */
  @VisibleForTesting
  static boolean raisedTo(
      String label,
      int vote,
      @Nullable Map<String, ApprovalInfo> oldApprovals,
      @Nullable Map<String, ApprovalInfo> approvals) {
    ApprovalInfo newVote = approvals == null ? null : approvals.get(label);
    if (newVote == null || newVote.value == null || newVote.value < vote) {
      return false;
    }
    ApprovalInfo oldVote = oldApprovals == null ? null : oldApprovals.get(label);
    return oldVote != null && oldVote.value != null && oldVote.value < vote;
  }

  /**
   * Schedules a push for the event's patch set if its uploader is trusted.
   *
   * @param replaced whether this patch set supersedes earlier ones whose branches should be
   *     deleted.
   */
  private void pushIfTrustedLater(RevisionEvent event, boolean replaced) {
    ChangeInfo change = event.getChange();
    Project.NameKey project = Project.nameKey(change.project);
    Optional<CiConfig> ci = ciConfigs.of(project);
    if (ci.isEmpty() || !canPush(change)) {
      return;
    }
    PatchSet.Id patchSet = patchSetOf(change, event.getRevision()._number);
    AccountInfo uploader = event.getRevision().uploader;
    runLater(
        project,
        ci.get(),
        patchSet,
        () -> {
          if (isTrusted(ci.get(), uploader)) {
            ciRepository.pushPatchSet(project, ci.get(), patchSet);
          }
          if (replaced && patchSet.get() > 1) {
            ciRepository.deleteChangeBranches(ci.get(), patchSet.changeId(), patchSet.get());
          }
        });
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
        project,
        ci.get(),
        id,
        () -> ciRepository.deleteChangeBranches(ci.get(), id, Integer.MAX_VALUE));
  }

  /** Returns whether the change is eligible to be pushed to CI. */
  private static boolean canPush(ChangeInfo change) {
    return change.status == ChangeStatus.NEW
        && RefNames.fullName(change.branch).startsWith(RefNames.REFS_HEADS)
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

  private void runLater(Project.NameKey project, CiConfig ci, Object what, Task task) {
    @SuppressWarnings("unused")
    Future<?> possiblyIgnoredError =
        workQueue
            .getDefaultQueue()
            .submit(
                () -> {
                  try {
                    task.run();
                  } catch (Exception e) {
                    LOG.error("Cannot update {} of {} on {}", what, project, ci.repository(), e);
                  }
                });
  }
}
