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

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Splitter;
import com.google.common.base.Strings;
import com.google.common.collect.Iterables;
import com.google.gerrit.common.Nullable;
import com.google.gerrit.entities.Account;
import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.PatchSet;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.api.GerritApi;
import com.google.gerrit.extensions.api.changes.ChangeApi;
import com.google.gerrit.extensions.api.changes.DraftInput;
import com.google.gerrit.extensions.api.changes.ReviewInput;
import com.google.gerrit.extensions.api.changes.ReviewInput.CommentInput;
import com.google.gerrit.extensions.api.changes.ReviewInput.DraftHandling;
import com.google.gerrit.extensions.client.Comment.Range;
import com.google.gerrit.extensions.client.ListChangesOption;
import com.google.gerrit.extensions.client.Side;
import com.google.gerrit.extensions.common.CommentInfo;
import com.google.gerrit.extensions.restapi.AuthException;
import com.google.gerrit.extensions.restapi.ResourceNotFoundException;
import com.google.gerrit.extensions.restapi.RestApiException;
import com.google.gerrit.server.git.GitRepositoryManager;
import com.google.gerrit.server.notedb.ChangeNotes;
import com.google.gerrit.server.util.ManualRequestContext;
import com.google.gerrit.server.util.OneOffRequestContext;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.BotMessages;
import com.googlesource.gerrit.plugins.github.app.GitHubApp;
import com.googlesource.gerrit.plugins.github.app.GitHubAppAccount;
import com.googlesource.gerrit.plugins.github.app.GitHubAppApi;
import com.googlesource.gerrit.plugins.github.comments.SyncedComments.Kind;
import com.googlesource.gerrit.plugins.github.git.GitHubAccounts;
import com.googlesource.gerrit.plugins.github.git.GitHubUser;
import com.googlesource.gerrit.plugins.github.git.PullRequestLinks;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.eclipse.jgit.errors.ConfigInvalidException;
import org.eclipse.jgit.lib.Repository;
import org.kohsuke.github.GHPullRequest;
import org.kohsuke.github.GHPullRequestReviewComment;
import org.kohsuke.github.GHPullRequestReviewState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Imports the comments made on pull requests on GitHub into the changes that the pull requests are
 * imported as, as their authors.
 *
 * <p>The authors of comments get an account if they have none yet, which they use when they sign in
 * with GitHub later on. When the account of an author cannot see the change, the comment is
 * imported as the GitHub App, mentioning its author.
 */
@Singleton
public class GitHubCommentImporter {
  private static final Logger LOG = LoggerFactory.getLogger(GitHubCommentImporter.class);

  private static final String CODE_REVIEW = "Code-Review";

  /** Who posts the comments of a GitHub user on a change. */
  private record Poster(Account.Id account, @Nullable String mention) {
    /**
     * Returns the text of a comment or a review, mentioning its author if it is posted on their
     * behalf.
     *
     * @param template the template of the text posted on behalf of the author, such as {@link
     *     BotMessages#GITHUB_COMMENT_ON_BEHALF}.
     */
    String text(String template, String text) {
      return mention == null ? text : String.format(template, mention, text);
    }
  }

  /** A comment to post on a patch set, from a review comment on GitHub. */
  private record Placed(int patchSet, DraftInput draft) {}

  /** A draft created for a review comment on GitHub. */
  private record Draft(int patchSet, String id, long gitHubId) {}

  private final GitHubApp gitHubApp;
  private final GitHubAppApi gitHubAppApi;
  private final PullRequestLinks pullRequestLinks;
  private final GitHubAccounts gitHubAccounts;
  private final GitHubAppAccount appAccount;
  private final CommentLinks commentLinks;
  private final ImportedBodies importedBodies;
  private final GitRepositoryManager repoManager;
  private final ChangeNotes.Factory changeNotesFactory;
  private final OneOffRequestContext requestContext;
  private final GerritApi gerritApi;

  @Inject
  GitHubCommentImporter(
      GitHubApp gitHubApp,
      GitHubAppApi gitHubAppApi,
      PullRequestLinks pullRequestLinks,
      GitHubAccounts gitHubAccounts,
      GitHubAppAccount appAccount,
      CommentLinks commentLinks,
      ImportedBodies importedBodies,
      GitRepositoryManager repoManager,
      ChangeNotes.Factory changeNotesFactory,
      OneOffRequestContext requestContext,
      GerritApi gerritApi) {
    this.gitHubApp = gitHubApp;
    this.gitHubAppApi = gitHubAppApi;
    this.pullRequestLinks = pullRequestLinks;
    this.gitHubAccounts = gitHubAccounts;
    this.appAccount = appAccount;
    this.commentLinks = commentLinks;
    this.importedBodies = importedBodies;
    this.repoManager = repoManager;
    this.changeNotesFactory = changeNotesFactory;
    this.requestContext = requestContext;
    this.gerritApi = gerritApi;
  }

  /**
   * Imports a comment on the conversation of a pull request as a message on its change.
   *
   * @param repository the repository of the pull request, as owner/name.
   * @param login the GitHub login of the author of the comment.
   * @param commentId the ID of the comment on GitHub.
   */
  public void importConversationComment(
      String repository, int pullRequestNumber, String login, long commentId, String body)
      throws IOException, RestApiException, ConfigInvalidException {
    Project.NameKey project = Project.nameKey(repository);
    GHPullRequest pr = gitHubApp.getRepository(repository).getPullRequest(pullRequestNumber);
    Optional<Change.Id> change = pullRequestLinks.changeOf(project, pr);
    if (change.isEmpty()) {
      LOG.debug(
          "Pull request {} of {} is not imported: ignoring comment", pullRequestNumber, repository);
      return;
    }

    Poster poster = posterOf(project, change.get(), login);
    ReviewInput review = new ReviewInput();
    review.message = poster.text(BotMessages.GITHUB_COMMENT_ON_BEHALF, importedBodies.of(body));
    review.tag = SyncedComments.gerritTag(Kind.ISSUE_COMMENT, commentId);
    try (ManualRequestContext ctx = requestContext.openAs(poster.account())) {
      gerritApi.changes().id(project.get(), change.get().get()).current().review(review);
    }
  }

  /**
   * Imports a review of a pull request into its change: its body as a message, its state as a vote
   * on Code-Review, and its comments as comments on the patch sets that the commented commits are
   * imported as.
   *
   * @param repository the repository of the pull request, as owner/name.
   * @param login the GitHub login of the author of the review.
   */
  public void importReview(
      String repository,
      int pullRequestNumber,
      String login,
      long reviewId,
      GHPullRequestReviewState state,
      @Nullable String body)
      throws IOException, RestApiException, ConfigInvalidException {
    Project.NameKey project = Project.nameKey(repository);
    GHPullRequest pr = gitHubApp.getRepository(repository).getPullRequest(pullRequestNumber);
    Optional<Change.Id> change = pullRequestLinks.changeOf(project, pr);
    if (change.isEmpty()) {
      LOG.debug(
          "Pull request {} of {} is not imported: ignoring review", pullRequestNumber, repository);
      return;
    }
    List<GHPullRequestReviewComment> comments = new ArrayList<>();
    for (GHPullRequestReviewComment comment : pr.listReviewComments()) {
      if (comment.getPullRequestReviewId() != null
          && comment.getPullRequestReviewId() == reviewId) {
        comments.add(comment);
      }
    }
    comments.sort(Comparator.comparingLong(GHPullRequestReviewComment::getId));

    Poster poster = posterOf(project, change.get(), login);
    try (ManualRequestContext ctx = requestContext.openAs(poster.account())) {
      postReview(repository, project, change.get(), poster, reviewId, state, body, comments);
    }
  }

  private void postReview(
      String repository,
      Project.NameKey project,
      Change.Id change,
      Poster poster,
      long reviewId,
      GHPullRequestReviewState state,
      @Nullable String body,
      List<GHPullRequestReviewComment> comments)
      throws IOException, RestApiException {
    ChangeApi changeApi = gerritApi.changes().id(project.get(), change.get());
    ReviewInput review = new ReviewInput();
    review.tag = SyncedComments.gerritTag(Kind.REVIEW, reviewId);

    List<String> message = new ArrayList<>();
    Optional<Integer> vote = poster.mention() == null ? voteOf(changeApi, state) : Optional.empty();
    if (vote.isPresent()) {
      review.label(CODE_REVIEW, vote.get());
    } else if (state == GHPullRequestReviewState.APPROVED) {
      message.add(BotMessages.GITHUB_APPROVED);
    } else if (state == GHPullRequestReviewState.CHANGES_REQUESTED) {
      message.add(BotMessages.GITHUB_CHANGES_REQUESTED);
    }
    if (!Strings.isNullOrEmpty(body)) {
      message.add(importedBodies.of(body));
    }

    Map<GHPullRequestReviewComment, Placed> placed = new LinkedHashMap<>();
    ChangeCommentLinks links = commentLinks.read(project, change);
    Map<String, CommentInfo> publishedComments = new HashMap<>();
    for (CommentInfo comment : changeApi.commentsRequest().getAsList()) {
      publishedComments.put(comment.id, comment);
    }
    ChangeNotes notes = changeNotesFactory.createChecked(project, change);
    Collection<String> currentFiles = changeApi.current().files().keySet();
    try (Repository repo = repoManager.openRepository(project);
        ImportedPatchSets patchSets =
            new ImportedPatchSets(gitHubAppApi, repository, repo, notes.getPatchSets().values())) {
      for (GHPullRequestReviewComment comment : comments) {
        String commentBody = importedBodies.of(comment.getBody());
        Optional<Placed> place = replyTo(comment, commentBody, links, publishedComments);
        if (place.isEmpty()) {
          place = placeOnLine(comment, commentBody, patchSets);
        }
        if (place.isEmpty()) {
          place = placeOnFile(comment, commentBody, notes.getCurrentPatchSet(), currentFiles);
        }
        if (place.isEmpty()) {
          message.add(
              String.format(
                  BotMessages.GITHUB_COMMENT_ON_FILE,
                  comment.getPath(),
                  quote(comment),
                  commentBody));
          continue;
        }
        place.get().draft().message =
            poster.text(BotMessages.GITHUB_COMMENT_ON_BEHALF, place.get().draft().message);
        placed.put(comment, place.get());
      }
    }

    if (message.isEmpty() && placed.isEmpty() && review.labels == null) {
      return;
    }
    if (!message.isEmpty()) {
      review.message =
          poster.text(BotMessages.GITHUB_REVIEW_ON_BEHALF, String.join("\n\n", message));
    }

    List<Draft> drafts = new ArrayList<>();
    try {
      for (Map.Entry<GHPullRequestReviewComment, Placed> place : placed.entrySet()) {
        int patchSet = place.getValue().patchSet();
        String id = changeApi.revision(patchSet).createDraft(place.getValue().draft()).get().id;
        drafts.add(new Draft(patchSet, id, place.getKey().getId()));
      }
      if (!drafts.isEmpty()) {
        review.drafts = DraftHandling.PUBLISH_ALL_REVISIONS;
        review.draftIdsToPublish = drafts.stream().map(Draft::id).toList();
      }
      changeApi.current().review(review);
    } catch (RestApiException | RuntimeException e) {
      for (Draft draft : drafts) {
        try {
          changeApi.revision(draft.patchSet()).draft(draft.id()).delete();
        } catch (RestApiException deleteFailure) {
          e.addSuppressed(deleteFailure);
        }
      }
      throw e;
    }

    if (!drafts.isEmpty()) {
      commentLinks.update(
          project, change, l -> drafts.forEach(draft -> l.link(draft.id(), draft.gitHubId())));
    }
  }

  /**
   * Resolves or unresolves the thread on a change of a review thread of its pull request, by
   * replying to its latest comment, unless it is already resolved or unresolved.
   *
   * @param repository the repository of the pull request, as owner/name.
   * @param login the GitHub login of the user who resolved or unresolved the thread.
   * @param commentIds the IDs of the review comments of the thread on GitHub.
   */
  public void importThreadResolution(
      String repository,
      int pullRequestNumber,
      String login,
      Collection<Long> commentIds,
      boolean resolved)
      throws IOException, RestApiException, ConfigInvalidException {
    Project.NameKey project = Project.nameKey(repository);
    GHPullRequest pr = gitHubApp.getRepository(repository).getPullRequest(pullRequestNumber);
    Optional<Change.Id> change = pullRequestLinks.changeOf(project, pr);
    if (change.isEmpty()) {
      LOG.debug(
          "Pull request {} of {} is not imported: ignoring thread", pullRequestNumber, repository);
      return;
    }
    ChangeCommentLinks links = commentLinks.read(project, change.get());
    List<String> linkedComments =
        commentIds.stream().flatMap(id -> links.gerritUuidOf(id).stream()).toList();
    if (linkedComments.isEmpty()) {
      LOG.debug("Thread of {} is not imported: ignoring its resolution", commentIds);
      return;
    }

    Poster poster = posterOf(project, change.get(), login);
    try (ManualRequestContext ctx = requestContext.openAs(poster.account())) {
      ChangeApi changeApi = gerritApi.changes().id(project.get(), change.get().get());
      Map<String, CommentInfo> comments = new HashMap<>();
      for (CommentInfo comment : changeApi.commentsRequest().getAsList()) {
        comments.put(comment.id, comment);
      }
      Optional<CommentInfo> latest =
          comments.values().stream()
              .filter(c -> linkedComments.contains(rootOf(c, comments).id))
              .max(Comparator.comparing(CommentInfo::getUpdated));
      if (latest.isEmpty()) {
        return;
      }
      boolean alreadyResolved = !Boolean.TRUE.equals(latest.get().unresolved);
      if (alreadyResolved == resolved) {
        return;
      }

      CommentInput reply = new CommentInput();
      reply.inReplyTo = latest.get().id;
      reply.side = latest.get().side;
      reply.parent = latest.get().parent;
      reply.line = latest.get().line;
      reply.range = latest.get().range;
      reply.unresolved = !resolved;
      reply.message =
          poster.text(
              BotMessages.GITHUB_COMMENT_ON_BEHALF,
              resolved ? BotMessages.GITHUB_THREAD_RESOLVED : BotMessages.GITHUB_THREAD_UNRESOLVED);
      ReviewInput review = new ReviewInput();
      review.tag = SyncedComments.GERRIT_TAG;
      review.comments = Map.of(latest.get().path, List.of(reply));
      changeApi.revision(latest.get().patchSet).review(review);
    }
  }

  private static CommentInfo rootOf(CommentInfo comment, Map<String, CommentInfo> comments) {
    CommentInfo root = comment;
    while (root.inReplyTo != null && comments.containsKey(root.inReplyTo)) {
      root = comments.get(root.inReplyTo);
    }
    return root;
  }

  /** Places a reply on GitHub in the thread of the comment it replies to on the change. */
  private static Optional<Placed> replyTo(
      GHPullRequestReviewComment comment,
      String body,
      ChangeCommentLinks links,
      Map<String, CommentInfo> publishedComments) {
    if (comment.getInReplyToId() <= 0) {
      return Optional.empty();
    }
    Optional<CommentInfo> parent =
        links.gerritUuidOf(comment.getInReplyToId()).map(publishedComments::get);
    if (parent.isEmpty()) {
      return Optional.empty();
    }
    DraftInput draft = new DraftInput();
    draft.path = parent.get().path;
    draft.side = parent.get().side;
    draft.parent = parent.get().parent;
    draft.line = parent.get().line;
    draft.range = parent.get().range;
    draft.inReplyTo = parent.get().id;
    draft.message = body;
    return Optional.of(new Placed(parent.get().patchSet, draft));
  }

  /**
   * Places a review comment on the lines it is on, in the patch set that the commented commit is
   * imported as, widening ranges to whole lines.
   */
  private static Optional<Placed> placeOnLine(
      GHPullRequestReviewComment comment, String body, ImportedPatchSets patchSets)
      throws IOException {
    boolean current = comment.getLine() > 0;
    int line = current ? comment.getLine() : comment.getOriginalLine();
    int startLine = current ? comment.getStartLine() : comment.getOriginalStartLine();
    String commit = current ? comment.getCommitId() : comment.getOriginalCommitId();
    Optional<PatchSet> patchSet = commit == null ? Optional.empty() : patchSets.of(commit);
    if (patchSet.isEmpty()) {
      return Optional.empty();
    }

    DraftInput draft = newTopLevelDraft(comment, body);
    boolean parent = comment.getSide() == GHPullRequestReviewComment.Side.LEFT;
    if (parent) {
      draft.side = Side.PARENT;
    }
    if (line > 0) {
      draft.line = line;
      if (startLine > 0 && startLine < line) {
        OptionalInt endCharacter =
            patchSets.lineLength(patchSet.get(), parent, comment.getPath(), line);
        if (endCharacter.isPresent()) {
          draft.range = new Range();
          draft.range.startLine = startLine;
          draft.range.startCharacter = 0;
          draft.range.endLine = line;
          draft.range.endCharacter = endCharacter.getAsInt();
        }
      }
    }
    return Optional.of(new Placed(patchSet.get().number(), draft));
  }

  /**
   * Places a review comment that cannot be placed on its lines on its file in the current patch
   * set, quoting the lines.
   */
  private static Optional<Placed> placeOnFile(
      GHPullRequestReviewComment comment,
      String body,
      PatchSet currentPatchSet,
      Collection<String> files) {
    if (!files.contains(comment.getPath())) {
      return Optional.empty();
    }
    DraftInput draft = newTopLevelDraft(comment, body);
    draft.message = quote(comment) + body;
    return Optional.of(new Placed(currentPatchSet.number(), draft));
  }

  private static DraftInput newTopLevelDraft(GHPullRequestReviewComment comment, String body) {
    DraftInput draft = new DraftInput();
    draft.path = comment.getPath();
    draft.message = body;
    draft.unresolved = true;
    return draft;
  }

  /** Quotes the lines that a review comment is on, as found at the end of its diff hunk. */
  @VisibleForTesting
  static String quote(GHPullRequestReviewComment comment) {
    boolean current = comment.getLine() > 0;
    int line = current ? comment.getLine() : comment.getOriginalLine();
    int startLine = current ? comment.getStartLine() : comment.getOriginalStartLine();
    if (line <= 0 || comment.getDiffHunk() == null) {
      return "";
    }
    int count = startLine > 0 && startLine < line ? line - startLine + 1 : 1;
    List<String> hunk = Splitter.on('\n').splitToList(comment.getDiffHunk());
    StringBuilder quote =
        new StringBuilder(
            (count == 1
                    ? String.format(BotMessages.GITHUB_QUOTED_LINE, line)
                    : String.format(BotMessages.GITHUB_QUOTED_LINES, startLine, line))
                + "\n");
    for (String hunkLine : Iterables.skip(hunk, Math.max(0, hunk.size() - count))) {
      quote.append("> ").append(hunkLine.isEmpty() ? "" : hunkLine.substring(1)).append('\n');
    }
    return quote.append('\n').toString();
  }

  /**
   * Returns the vote on Code-Review of the current account for the state of a review on GitHub: the
   * highest vote it may give for approvals, and -1, or the lowest if it may not, for requests for
   * changes.
   */
  private static Optional<Integer> voteOf(ChangeApi changeApi, GHPullRequestReviewState state)
      throws RestApiException {
    if (state != GHPullRequestReviewState.APPROVED
        && state != GHPullRequestReviewState.CHANGES_REQUESTED) {
      return Optional.empty();
    }
    Collection<String> permitted =
        changeApi
            .get(EnumSet.of(ListChangesOption.DETAILED_LABELS))
            .permittedLabels
            .get(CODE_REVIEW);
    if (permitted == null) {
      return Optional.empty();
    }
    List<Integer> values =
        permitted.stream().map(v -> Integer.parseInt(v.trim())).sorted().toList();
    if (state == GHPullRequestReviewState.APPROVED) {
      int highest = values.get(values.size() - 1);
      return highest > 0 ? Optional.of(highest) : Optional.empty();
    }
    if (values.contains(-1)) {
      return Optional.of(-1);
    }
    int lowest = values.get(0);
    return lowest < 0 ? Optional.of(lowest) : Optional.empty();
  }

  /**
   * Returns who posts the comments of a GitHub user on a change: the account of the user, which is
   * registered if the user has none yet, or the GitHub App on behalf of the user if the account
   * cannot see the change.
   */
  private Poster posterOf(Project.NameKey project, Change.Id change, String login)
      throws IOException, RestApiException, ConfigInvalidException {
    Account.Id author =
        gitHubAccounts.getOrRegister(GitHubUser.of(gitHubApp.getHub(project.get()).getUser(login)));
    try (ManualRequestContext ctx = requestContext.openAs(author)) {
      var unused = gerritApi.changes().id(project.get(), change.get()).get();
      return new Poster(author, null);
    } catch (AuthException | ResourceNotFoundException e) {
      LOG.info("{} cannot see change {}: commenting as the GitHub App", login, change);
      return new Poster(appAccount.getId(), login);
    }
  }
}
