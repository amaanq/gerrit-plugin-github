// Copyright (C) 2012 The Android Open Source Project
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

import com.google.gerrit.entities.Account;
import com.google.gerrit.entities.BranchNameKey;
import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.PatchSet;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.api.GerritApi;
import com.google.gerrit.extensions.api.changes.AbandonInput;
import com.google.gerrit.extensions.api.changes.RestoreInput;
import com.google.gerrit.extensions.restapi.RestApiException;
import com.google.gerrit.server.ChangeUtil;
import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.IdentifiedUser.GenericFactory;
import com.google.gerrit.server.Sequences;
import com.google.gerrit.server.change.ChangeInserter;
import com.google.gerrit.server.change.PatchSetInserter;
import com.google.gerrit.server.change.WorkInProgressOp;
import com.google.gerrit.server.notedb.ChangeNotes;
import com.google.gerrit.server.project.InvalidChangeOperationException;
import com.google.gerrit.server.project.NoSuchChangeException;
import com.google.gerrit.server.query.change.ChangeData;
import com.google.gerrit.server.query.change.InternalChangeQuery;
import com.google.gerrit.server.update.BatchUpdate;
import com.google.gerrit.server.update.UpdateException;
import com.google.gerrit.server.util.ManualRequestContext;
import com.google.gerrit.server.util.OneOffRequestContext;
import com.google.inject.Inject;
import com.google.inject.Provider;
import com.googlesource.gerrit.plugins.github.BotMessages;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Ref;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.FooterKey;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PullRequestCreateChange {
  private static final Logger LOG = LoggerFactory.getLogger(PullRequestCreateChange.class);
  private static final FooterKey CHANGE_ID = new FooterKey("Change-Id");

  private final ChangeInserter.Factory changeInserterFactory;
  private final PatchSetInserter.Factory patchSetInserterFactory;
  private final GenericFactory userFactory;
  private final Provider<InternalChangeQuery> queryProvider;
  private final BatchUpdate.Factory updateFactory;
  private final OneOffRequestContext requestContext;
  private final GerritApi gApi;
  private final WorkInProgressOp.Factory workInProgressOpFactory;
  private final Sequences sequences;

  @Inject
  PullRequestCreateChange(
      ChangeInserter.Factory changeInserterFactory,
      PatchSetInserter.Factory patchSetInserterFactory,
      IdentifiedUser.GenericFactory userFactory,
      Provider<InternalChangeQuery> queryProvider,
      BatchUpdate.Factory batchUpdateFactory,
      OneOffRequestContext requestContext,
      GerritApi gApi,
      WorkInProgressOp.Factory workInProgressOpFactory,
      Sequences sequences) {
    this.changeInserterFactory = changeInserterFactory;
    this.patchSetInserterFactory = patchSetInserterFactory;
    this.userFactory = userFactory;
    this.queryProvider = queryProvider;
    this.updateFactory = batchUpdateFactory;
    this.requestContext = requestContext;
    this.gApi = gApi;
    this.workInProgressOpFactory = workInProgressOpFactory;
    this.sequences = sequences;
  }

  /** What adding a pull request commit to a change did. */
  public enum Outcome {
    /** A new change was created for the commit. */
    CREATED,
    /** The commit was added as a new patch set of an existing change. */
    UPDATED,
    /** The current patch set of an existing change already has the same content as the commit. */
    UNCHANGED
  }

  /** The change a pull request commit was added to, and how. */
  public record Result(Change.Id changeId, Outcome outcome) {}

  public Result addCommitToChange(
      final Project project,
      final Repository repo,
      final String destinationBranch,
      final Account.Id pullRequestOwner,
      final RevCommit pullRequestCommit,
      final String pullRequestMessage,
      final String topic,
      final List<String> groups,
      final boolean workInProgress)
      throws NoSuchChangeException,
          IOException,
          InvalidChangeOperationException,
          UpdateException,
          RestApiException {
    try (BatchUpdate bu =
        updateFactory.create(
            project.getNameKey(), userFactory.create(pullRequestOwner), Instant.now())) {

      return internalAddCommitToChange(
          bu,
          project,
          repo,
          destinationBranch,
          pullRequestCommit,
          pullRequestMessage,
          topic,
          groups,
          workInProgress);
    }
  }

  public Result internalAddCommitToChange(
      BatchUpdate bu,
      final Project project,
      final Repository repo,
      final String destinationBranch,
      final RevCommit pullRequestCommit,
      final String pullRequestMesage,
      final String topic,
      final List<String> groups,
      final boolean workInProgress)
      throws InvalidChangeOperationException, IOException, UpdateException, RestApiException {
    if (destinationBranch == null || destinationBranch.length() == 0) {
      throw new InvalidChangeOperationException("Destination branch cannot be null or empty");
    }
    Ref destRef = repo.findRef(destinationBranch);
    if (destRef == null) {
      throw new InvalidChangeOperationException("Branch " + destinationBranch + " does not exist.");
    }

    String pullRequestSha1 = pullRequestCommit.getId().getName();
    final List<String> idList = pullRequestCommit.getFooterLines(CHANGE_ID);
    if (idList.isEmpty()) {
      throw new InvalidChangeOperationException(
          "Pull request commit ID " + pullRequestSha1 + " has no Change-Id");
    }
    Change.Key changeKey = Change.key(idList.get(idList.size() - 1).trim());

    String branchName = destRef.getName();
    List<ChangeData> destChanges =
        queryProvider
            .get()
            .byBranchKey(
                BranchNameKey.create(
                    project.getNameKey(),
                    branchName.startsWith(REFS_HEADS)
                        ? branchName.substring(REFS_HEADS.length())
                        : branchName),
                changeKey);

    if (destChanges.size() > 1) {
      throw new InvalidChangeOperationException(
          "Multiple Changes with Change-ID "
              + changeKey
              + " already exist on the target branch: cannot add a new patch-set "
              + destinationBranch);
    }

    if (destChanges.size() == 1 && destChanges.get(0).change().isAbandoned()) {
      // The pull request was closed then reopened.
      restoreChange(project.getNameKey(), destChanges.get(0).change());
      destChanges = queryProvider.get().byLegacyChangeId(destChanges.get(0).getId());
    }

    if (destChanges.size() == 1) {
      // The change key exists on the destination branch: adding a new
      // patch-set
      ChangeData destChangeData = destChanges.get(0);
      Change destChange = destChangeData.change();
      if (hasSameContent(repo, destChangeData.currentPatchSet().commitId(), pullRequestCommit)) {
        LOG.debug(
            "Pull request commit ID "
                + pullRequestSha1
                + " has the same content as the current patch-set of Change-Id="
                + destChange.getId());
        if (destChange.isWorkInProgress() != workInProgress) {
          bu.addOp(
              destChange.getId(),
              workInProgressOpFactory.create(
                  workInProgress,
                  new WorkInProgressOp.Input(getWorkInProgressMessage(workInProgress))));
          bu.execute();
        }
        return new Result(destChange.getId(), Outcome.UNCHANGED);
      }
      insertPatchSet(
          bu,
          repo,
          destChange,
          pullRequestCommit,
          destChangeData.notes(),
          pullRequestMesage,
          groups,
          workInProgress);
      return new Result(destChange.getId(), Outcome.UPDATED);
    }

    // Change key not found on destination branch. We can create a new
    // change.
    return new Result(
        createNewChange(
            bu,
            pullRequestCommit,
            destinationBranch,
            pullRequestMesage,
            topic,
            groups,
            workInProgress),
        Outcome.CREATED);
  }

  private static String getWorkInProgressMessage(boolean workInProgress) {
    return workInProgress
        ? BotMessages.CHANGE_PULL_REQUEST_DRAFT
        : BotMessages.CHANGE_PULL_REQUEST_READY;
  }

  /**
   * Abandons the open changes of a project with a Change-Id, as their owners.
   *
   * @return the abandoned changes.
   */
  public List<Change.Id> abandonChanges(
      Project.NameKey project, Change.Key changeKey, String message) throws RestApiException {
    List<Change.Id> abandoned = new ArrayList<>();
    for (ChangeData changeData : queryProvider.get().byKey(changeKey)) {
      Change change = changeData.change();
      if (!change.getProject().equals(project) || !change.isNew()) {
        continue;
      }
      try (ManualRequestContext ctx = requestContext.openAs(change.getOwner())) {
        AbandonInput input = new AbandonInput();
        input.message = message;
        gApi.changes().id(project.get(), change.getId().get()).abandon(input);
      }
      abandoned.add(change.getId());
    }
    return abandoned;
  }

  private void restoreChange(Project.NameKey project, Change change) throws RestApiException {
    try (ManualRequestContext ctx = requestContext.openAs(change.getOwner())) {
      RestoreInput input = new RestoreInput();
      input.message = BotMessages.CHANGE_PULL_REQUEST_REOPENED;
      gApi.changes().id(project.get(), change.getId().get()).restore(input);
    }
  }

  private static boolean hasSameContent(Repository repo, ObjectId commitId, RevCommit other)
      throws IOException {
    try (RevWalk revWalk = new RevWalk(repo)) {
      RevCommit commit = revWalk.parseCommit(commitId);
      return commit.getTree().equals(other.getTree())
          && Arrays.equals(commit.getParents(), other.getParents())
          && commit.getFullMessage().equals(other.getFullMessage());
    }
  }

  private void insertPatchSet(
      BatchUpdate bu,
      Repository git,
      Change change,
      RevCommit cherryPickCommit,
      ChangeNotes changeNotes,
      String pullRequestMessage,
      List<String> groups,
      boolean workInProgress)
      throws IOException, UpdateException, RestApiException {
    try (RevWalk revWalk = new RevWalk(git)) {
      PatchSet.Id psId = ChangeUtil.nextPatchSetId(git, change.currentPatchSetId());

      PatchSetInserter patchSetInserter =
          patchSetInserterFactory.create(changeNotes, psId, cherryPickCommit);
      patchSetInserter.setMessage(pullRequestMessage);
      patchSetInserter.setGroups(groups);
      patchSetInserter.setWorkInProgress(workInProgress);
      patchSetInserter.disableValidation();

      bu.addOp(change.getId(), patchSetInserter);
      bu.execute();
    }
  }

  private Change.Id createNewChange(
      BatchUpdate bu,
      RevCommit pullRequestCommit,
      String refName,
      String pullRequestMessage,
      String topic,
      List<String> groups,
      boolean workInProgress)
      throws UpdateException, RestApiException, IOException {
    ChangeInserter ins =
        changeInserterFactory.create(
            Change.id(sequences.nextChangeId()), pullRequestCommit, refName);

    ins.setMessage(pullRequestMessage);
    ins.setTopic(topic);
    ins.setGroups(groups);
    ins.setWorkInProgress(workInProgress);
    bu.insertChange(ins);
    bu.execute();

    return ins.getChange().getId();
  }
}
