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

package com.googlesource.gerrit.plugins.github.comments;

import static com.google.gerrit.server.update.context.RefUpdateContext.RefUpdateType.CHANGE_MODIFICATION;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Strings;
import com.google.gerrit.common.Nullable;
import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.ChangeMessage;
import com.google.gerrit.entities.HumanComment;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.restapi.RestApiException;
import com.google.gerrit.server.ChangeMessagesUtil;
import com.google.gerrit.server.CommentsUtil;
import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.notedb.ChangeNotes;
import com.google.gerrit.server.update.BatchUpdate;
import com.google.gerrit.server.update.BatchUpdateOp;
import com.google.gerrit.server.update.ChangeContext;
import com.google.gerrit.server.update.UpdateException;
import com.google.gerrit.server.update.context.RefUpdateContext;
import com.google.gerrit.server.util.time.TimeUtil;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.BotMessages;
import com.googlesource.gerrit.plugins.github.app.GitHubApp;
import com.googlesource.gerrit.plugins.github.app.GitHubAppAccount;
import com.googlesource.gerrit.plugins.github.comments.SyncedComments.Kind;
import com.googlesource.gerrit.plugins.github.git.PullRequestLinks;
import java.io.IOException;
import java.util.Optional;
import org.kohsuke.github.GHPullRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Edits the text that comments made on GitHub were imported as on changes when they are edited or
 * deleted on GitHub, so that the changes show their latest text.
 *
 * <p>Gerrit does not let published comments and messages be edited, but replaces their text when
 * they are deleted, by rewriting the history of the meta ref of the change, which is what is done
 * here too. The body of the comment is replaced in the text, which is noted as edited or deleted on
 * GitHub, keeping the rest of the text, such as the votes of a review.
 */
@Singleton
public class GitHubCommentEditor {
  private static final Logger LOG = LoggerFactory.getLogger(GitHubCommentEditor.class);

  private final GitHubApp gitHubApp;
  private final PullRequestLinks pullRequestLinks;
  private final CommentLinks commentLinks;
  private final ImportedBodies importedBodies;
  private final ChangeNotes.Factory changeNotesFactory;
  private final ChangeMessagesUtil changeMessagesUtil;
  private final CommentsUtil commentsUtil;
  private final BatchUpdate.Factory updateFactory;
  private final IdentifiedUser.GenericFactory userFactory;
  private final GitHubAppAccount appAccount;

  @Inject
  GitHubCommentEditor(
      GitHubApp gitHubApp,
      PullRequestLinks pullRequestLinks,
      CommentLinks commentLinks,
      ImportedBodies importedBodies,
      ChangeNotes.Factory changeNotesFactory,
      ChangeMessagesUtil changeMessagesUtil,
      CommentsUtil commentsUtil,
      BatchUpdate.Factory updateFactory,
      IdentifiedUser.GenericFactory userFactory,
      GitHubAppAccount appAccount) {
    this.gitHubApp = gitHubApp;
    this.pullRequestLinks = pullRequestLinks;
    this.commentLinks = commentLinks;
    this.importedBodies = importedBodies;
    this.changeNotesFactory = changeNotesFactory;
    this.changeMessagesUtil = changeMessagesUtil;
    this.commentsUtil = commentsUtil;
    this.updateFactory = updateFactory;
    this.userFactory = userFactory;
    this.appAccount = appAccount;
  }

  /**
   * Edits the message that a comment on the conversation of a pull request was imported as.
   *
   * @param repository the repository of the pull request, as owner/name.
   * @param oldBody the body of the comment before the edit.
   * @param newBody the body of the comment after the edit, or null if it was deleted.
   */
  public void editConversationComment(
      String repository,
      int pullRequestNumber,
      long commentId,
      String oldBody,
      @Nullable String newBody)
      throws IOException, UpdateException, RestApiException {
    editMessage(
        repository,
        pullRequestNumber,
        SyncedComments.gerritTag(Kind.ISSUE_COMMENT, commentId),
        oldBody,
        newBody);
  }

  /**
   * Edits the message that the body of a review of a pull request was imported in.
   *
   * @param repository the repository of the pull request, as owner/name.
   * @param oldBody the body of the review before the edit.
   * @param newBody the body of the review after the edit.
   */
  public void editReview(
      String repository, int pullRequestNumber, long reviewId, String oldBody, String newBody)
      throws IOException, UpdateException, RestApiException {
    editMessage(
        repository,
        pullRequestNumber,
        SyncedComments.gerritTag(Kind.REVIEW, reviewId),
        oldBody,
        newBody);
  }

  /**
   * Edits the comment that a review comment of a pull request was imported as, or the message of
   * its review if it was quoted in it, as it could not be placed on the change.
   *
   * @param repository the repository of the pull request, as owner/name.
   * @param reviewId the ID of the review that the comment was submitted with.
   * @param oldBody the body of the comment before the edit.
   * @param newBody the body of the comment after the edit, or null if it was deleted.
   */
  public void editReviewComment(
      String repository,
      int pullRequestNumber,
      long commentId,
      @Nullable Long reviewId,
      String oldBody,
      @Nullable String newBody)
      throws IOException, UpdateException, RestApiException {
    Optional<Target> target = targetOf(repository, pullRequestNumber);
    if (target.isEmpty()) {
      return;
    }
    Optional<String> uuid =
        commentLinks.read(target.get().project(), target.get().change()).gerritUuidOf(commentId);
    if (uuid.isEmpty()) {
      if (reviewId != null) {
        editMessage(
            target.get(), SyncedComments.gerritTag(Kind.REVIEW, reviewId), oldBody, newBody);
      }
      return;
    }
    ChangeNotes notes =
        changeNotesFactory.createChecked(target.get().project(), target.get().change());
    Optional<HumanComment> comment =
        notes.getHumanComments().values().stream()
            .filter(c -> c.key.uuid.equals(uuid.get()))
            .findFirst();
    if (comment.isEmpty()) {
      LOG.warn(
          "Comment {} of change {} is not found: not editing it",
          uuid.get(),
          target.get().change());
      return;
    }
    Optional<String> text =
        replaceBody(comment.get().message, importedBodies.of(oldBody), importedBodies.of(newBody));
    if (text.isEmpty()) {
      LOG.warn(
          "Comment {} of change {} does not have the body of review comment {}: not editing it",
          uuid.get(),
          target.get().change(),
          commentId);
      return;
    }
    update(
        target.get(),
        ctx ->
            commentsUtil.deleteCommentByRewritingHistory(
                ctx.getUpdate(ctx.getChange().currentPatchSetId()), comment.get().key, text.get()));
  }

  /** The change of a pull request. */
  private record Target(Project.NameKey project, Change.Id change) {}

  private Optional<Target> targetOf(String repository, int pullRequestNumber) throws IOException {
    Project.NameKey project = Project.nameKey(repository);
    GHPullRequest pr = gitHubApp.getRepository(repository).getPullRequest(pullRequestNumber);
    Optional<Change.Id> change = pullRequestLinks.changeOf(project, pr);
    if (change.isEmpty()) {
      LOG.debug(
          "Pull request {} of {} is not imported: ignoring edit", pullRequestNumber, repository);
    }
    return change.map(c -> new Target(project, c));
  }

  private void editMessage(
      String repository,
      int pullRequestNumber,
      String tag,
      String oldBody,
      @Nullable String newBody)
      throws IOException, UpdateException, RestApiException {
    Optional<Target> target = targetOf(repository, pullRequestNumber);
    if (target.isPresent()) {
      editMessage(target.get(), tag, oldBody, newBody);
    }
  }

  /** Edits the message tagged as imported from a comment on GitHub. */
  private void editMessage(Target target, String tag, String oldBody, @Nullable String newBody)
      throws IOException, UpdateException, RestApiException {
    ChangeNotes notes = changeNotesFactory.createChecked(target.project(), target.change());
    Optional<ChangeMessage> message =
        notes.getChangeMessages().stream().filter(m -> tag.equals(m.getTag())).findFirst();
    if (message.isEmpty()) {
      LOG.debug("No message of change {} is tagged {}: not editing it", target.change(), tag);
      return;
    }
    Optional<String> text =
        replaceBody(
            message.get().getMessage(), importedBodies.of(oldBody), importedBodies.of(newBody));
    if (text.isEmpty()) {
      LOG.warn(
          "Message {} of change {} does not have the body of {}: not editing it",
          message.get().getKey().uuid(),
          target.change(),
          tag);
      return;
    }
    String messageId = message.get().getKey().uuid();
    update(
        target,
        ctx ->
            changeMessagesUtil.replaceChangeMessage(
                ctx.getUpdate(ctx.getChange().currentPatchSetId()), messageId, text.get()));
  }

  /** An update of the history of a change. */
  private interface Rewrite {
    void apply(ChangeContext ctx);
  }

  private void update(Target target, Rewrite rewrite) throws UpdateException, RestApiException {
    BatchUpdateOp op =
        new BatchUpdateOp() {
          @Override
          public boolean updateChange(ChangeContext ctx) {
            rewrite.apply(ctx);
            return true;
          }
        };
    try (RefUpdateContext ctx = RefUpdateContext.open(CHANGE_MODIFICATION);
        BatchUpdate update =
            updateFactory.create(
                target.project(), userFactory.create(appAccount.getId()), TimeUtil.now())) {
      update.addOp(target.change(), op).execute();
    }
  }

  /**
   * Replaces the body of a comment on GitHub in the text it was imported in, noting that it was
   * edited or deleted on GitHub.
   *
   * <p>The body is looked for as whole lines, along with the note of a previous edit.
   *
   * @param newBody the body after the edit, or null if the comment was deleted.
   * @return the text with the body replaced, unless the body is not in it.
   */
  @VisibleForTesting
  static Optional<String> replaceBody(String text, String oldBody, @Nullable String newBody) {
    if (Strings.isNullOrEmpty(oldBody)) {
      return Optional.empty();
    }
    String replacement =
        newBody == null ? BotMessages.GITHUB_DELETED : newBody + "\n\n" + BotMessages.GITHUB_EDITED;
    for (String old : new String[] {oldBody + "\n\n" + BotMessages.GITHUB_EDITED, oldBody}) {
      int start = indexOfLines(text, old);
      if (start >= 0) {
        return Optional.of(
            text.substring(0, start) + replacement + text.substring(start + old.length()));
      }
    }
    return Optional.empty();
  }

  /** Returns where some lines start in a text, as whole lines, or -1 if they are not in it. */
  private static int indexOfLines(String text, String lines) {
    for (int start = text.indexOf(lines); start >= 0; start = text.indexOf(lines, start + 1)) {
      int end = start + lines.length();
      if ((start == 0 || text.charAt(start - 1) == '\n')
          && (end == text.length() || text.charAt(end) == '\n')) {
        return start;
      }
    }
    return -1;
  }
}
