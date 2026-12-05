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

import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Splitter;
import com.google.gerrit.common.Nullable;
import com.google.gerrit.entities.Account;
import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.ChangeMessage;
import com.google.gerrit.entities.HumanComment;
import com.google.gerrit.entities.Patch;
import com.google.gerrit.entities.PatchSet;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.common.ApprovalInfo;
import com.google.gerrit.extensions.events.CommentAddedListener;
import com.google.gerrit.extensions.registration.DynamicItem;
import com.google.gerrit.server.account.AccountCache;
import com.google.gerrit.server.account.AccountState;
import com.google.gerrit.server.config.UrlFormatter;
import com.google.gerrit.server.git.GitRepositoryManager;
import com.google.gerrit.server.git.WorkQueue;
import com.google.gerrit.server.notedb.ChangeNotes;
import com.google.gerrit.server.util.LabelVote;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.BotMessages;
import com.googlesource.gerrit.plugins.github.app.GitHubAppAccount;
import com.googlesource.gerrit.plugins.github.app.GitHubAppApi;
import com.googlesource.gerrit.plugins.github.app.GitHubAppApi.GitHubApiException;
import com.googlesource.gerrit.plugins.github.git.GitHubAccounts;
import com.googlesource.gerrit.plugins.github.git.PullRequestLinks;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.regex.Pattern;
import org.eclipse.jgit.diff.RawText;
import org.eclipse.jgit.lib.ObjectId;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.revwalk.RevCommit;
import org.eclipse.jgit.revwalk.RevWalk;
import org.eclipse.jgit.treewalk.EmptyTreeIterator;
import org.eclipse.jgit.treewalk.TreeWalk;
import org.eclipse.jgit.treewalk.filter.TreeFilter;
import org.kohsuke.github.GHPullRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Posts the comments made on changes on Gerrit on the pull requests that the changes are imported
 * from, as the GitHub App, mentioning their authors.
 *
 * <p>Messages are posted on the conversation of the pull request. Comments on lines are posted as a
 * review of the head of the pull request when they are on a patch set with the same tree, on lines
 * of the diff of the pull request, which are the only lines that GitHub takes comments on, and are
 * quoted in the review otherwise. Replies to comments that are linked to review comments are posted
 * as replies to the review comments.
 */
@Singleton
public class GerritCommentExporter implements CommentAddedListener {
  private static final Logger LOG = LoggerFactory.getLogger(GerritCommentExporter.class);

  /**
   * The paragraphs that Gerrit adds to the messages of reviews, around the text of the reviewer.
   */
  private static final Pattern PATCH_SET_HEADER = Pattern.compile("^Patch Set \\d+:");

  private static final Pattern COMMENT_COUNT = Pattern.compile("^\\(\\d+ comments?\\)$");
  private static final String COPIED_VOTES =
      "Copied votes on follow-up patch sets have been updated:";
  private static final String CODE_REVIEW = "Code-Review";

  /** A review of a change: its message and its comments. */
  private record Review(ChangeNotes notes, ChangeMessage message, List<HumanComment> comments) {}

  private static final int PAGE_SIZE = 100;
  private static final int MAX_THREAD_PAGES = 10;
  private static final String REVIEW_THREADS_QUERY =
      "query($owner: String!, $name: String!, $number: Int!, $cursor: String) {"
          + " repository(owner: $owner, name: $name) { pullRequest(number: $number) {"
          + " reviewThreads(first: 100, after: $cursor) {"
          + " pageInfo { hasNextPage endCursor }"
          + " nodes { id isResolved comments(first: 100) { nodes { databaseId } } } } } } }";
  private static final String RESOLVE_THREAD_MUTATION =
      "mutation($id: ID!) { resolveReviewThread(input: {threadId: $id}) { thread { id } } }";
  private static final String UNRESOLVE_THREAD_MUTATION =
      "mutation($id: ID!) { unresolveReviewThread(input: {threadId: $id}) { thread { id } } }";
  private static final int MAX_FILE_PAGES = 30;

  private final PullRequestLinks pullRequestLinks;
  private final ChangeNotes.Factory changeNotesFactory;
  private final GitRepositoryManager repoManager;
  private final GitHubAppApi api;
  private final GitHubAccounts gitHubAccounts;
  private final AccountCache accountCache;
  private final GitHubAppAccount appAccount;
  private final CommentLinks commentLinks;
  private final DynamicItem<UrlFormatter> urlFormatter;
  private final WorkQueue workQueue;

  @Inject
  GerritCommentExporter(
      PullRequestLinks pullRequestLinks,
      ChangeNotes.Factory changeNotesFactory,
      GitRepositoryManager repoManager,
      GitHubAppApi api,
      GitHubAccounts gitHubAccounts,
      AccountCache accountCache,
      GitHubAppAccount appAccount,
      CommentLinks commentLinks,
      DynamicItem<UrlFormatter> urlFormatter,
      WorkQueue workQueue) {
    this.pullRequestLinks = pullRequestLinks;
    this.changeNotesFactory = changeNotesFactory;
    this.repoManager = repoManager;
    this.api = api;
    this.gitHubAccounts = gitHubAccounts;
    this.accountCache = accountCache;
    this.appAccount = appAccount;
    this.commentLinks = commentLinks;
    this.urlFormatter = urlFormatter;
    this.workQueue = workQueue;
  }

  @Override
  public void onCommentAdded(CommentAddedListener.Event event) {
    Account.Id author = Account.id(event.getWho()._accountId);
    if (isAppAccount(author)) {
      return;
    }
    Project.NameKey project = Project.nameKey(event.getChange().project);
    Change.Id change = Change.id(event.getChange()._number);
    Optional<Integer> vote = changedVoteOf(event.getOldApprovals(), event.getApprovals());
    String votes = changedVotesOf(event.getOldApprovals(), event.getApprovals());
    String metaRevId = event.getChange().metaRevId;
    if (metaRevId == null) {
      LOG.warn("Comments of change {} have no meta revision: not posting them on GitHub", change);
      return;
    }
    // The review is read right away, as its message is named after the commit of the meta ref of
    // the change that it was written in, which comments edited from GitHub later rewrite.
    Optional<Review> review;
    try {
      review = read(project, change, ObjectId.fromString(metaRevId));
    } catch (Exception e) {
      LOG.error("Cannot read comments of change {} to post on GitHub", change, e);
      return;
    }
    if (review.isEmpty()) {
      return;
    }
    // Posting on GitHub in the background, so that GitHub does not hold up Gerrit.
    @SuppressWarnings("unused")
    Future<?> possiblyIgnoredError =
        workQueue
            .getDefaultQueue()
            .submit(
                () -> {
                  try {
                    export(project, change, author, vote, votes, review.get());
                  } catch (Exception e) {
                    LOG.error("Cannot post comments of change {} on GitHub", change, e);
                  }
                });
  }

  /**
   * Returns the vote on Code-Review of a review, if it changed it.
   *
   * <p>Gerrit gives the previous vote of every label, which is null when the review did not change
   * it, and 0 when there was none.
   */
  @VisibleForTesting
  static Optional<Integer> changedVoteOf(
      @Nullable Map<String, ApprovalInfo> oldApprovals, Map<String, ApprovalInfo> approvals) {
    ApprovalInfo oldApproval = oldApprovals == null ? null : oldApprovals.get(CODE_REVIEW);
    if (oldApproval == null || oldApproval.value == null) {
      return Optional.empty();
    }
    ApprovalInfo approval = approvals.get(CODE_REVIEW);
    return Optional.of(approval == null || approval.value == null ? 0 : approval.value);
  }

  private boolean isAppAccount(Account.Id account) {
    try {
      return account.equals(appAccount.getId());
    } catch (IllegalStateException e) {
      return false;
    }
  }

  /**
   * Posts the latest message of an author on a change, and its comments, on its pull request, as an
   * approval or a request for changes if it changed the vote of the author on Code-Review, which
   * also dismisses the review that carried the previous vote.
   *
   * @param gerritReview the review, as read when it was posted.
   */
  private void export(
      Project.NameKey project,
      Change.Id changeId,
      Account.Id author,
      Optional<Integer> vote,
      String votes,
      Review gerritReview)
      throws IOException {
    Optional<GHPullRequest> pr = pullRequestLinks.pullRequestOf(project, changeId);
    if (pr.isEmpty()) {
      return;
    }
    ChangeNotes notes = gerritReview.notes();
    ChangeMessage message = gerritReview.message();
    ChangeCommentLinks links = commentLinks.read(project, changeId);
    List<HumanComment> comments =
        gerritReview.comments().stream()
            .filter(c -> links.gitHubIdOf(c.key.uuid).isEmpty())
            .toList();

    String repository = project.get();
    int number = pr.get().getNumber();
    String changeUrl =
        urlFormatter.get().getChangeViewUrl(project, changeId).orElse("change " + changeId);
    String authorReference = referenceOf(author);
    List<String> body = new ArrayList<>();
    if (!votes.isEmpty()) {
      body.add(String.format(BotMessages.GERRIT_VOTES, votes));
    }
    String text = textOf(message.getMessage());
    if (!text.isEmpty()) {
      body.add(text);
    }
    List<HumanComment> replies = new ArrayList<>();
    Map<HumanComment, JsonObject> reviewComments = new LinkedHashMap<>();

    String head = pr.get().getHead().getSha();
    ObjectId headTree = treeOf(repository, head);
    Map<String, DiffHunks> hunksByPath = hunksOf(repository, number);
    try (Repository repo = repoManager.openRepository(project);
        RevWalk walk = new RevWalk(repo)) {
      for (HumanComment comment : comments) {
        if (Patch.PATCHSET_LEVEL.equals(comment.key.filename)) {
          body.add(comment.message);
          continue;
        }
        if (comment.parentUuid != null && links.gitHubIdOf(comment.parentUuid).isPresent()) {
          replies.add(comment);
          continue;
        }
        PatchSet patchSet = notes.getPatchSets().get(PatchSet.id(changeId, comment.key.patchSetId));
        boolean onHead =
            patchSet != null && walk.parseCommit(patchSet.commitId()).getTree().equals(headTree);
        Optional<JsonObject> reviewComment =
            onHead ? placeOnLine(comment, hunksByPath) : Optional.empty();
        if (reviewComment.isPresent()) {
          reviewComments.put(comment, reviewComment.get());
        } else {
          body.add(quoted(repo, walk, patchSet, comment));
        }
      }
    }

    Optional<Long> previousVoteReview = vote.flatMap(v -> links.voteReviewOf(author.get()));
    if (previousVoteReview.isPresent()) {
      dismiss(
          repository,
          number,
          previousVoteReview.get(),
          String.format(
              vote.get() == 0 ? BotMessages.GERRIT_VOTE_REMOVED : BotMessages.GERRIT_VOTE_CHANGED,
              authorReference,
              changeUrl));
    }
    String event =
        vote.map(v -> v > 0 ? "APPROVE" : v < 0 ? "REQUEST_CHANGES" : null).orElse("COMMENT");

    Map<String, Long> newLinks = new HashMap<>();
    Optional<Long> voteReview = Optional.empty();
    String header = String.format(BotMessages.GERRIT_REVIEW, authorReference, changeUrl);
    String messageId = message.getKey().uuid();
    if (!reviewComments.isEmpty() || !event.equals("COMMENT")) {
      JsonObject review = new JsonObject();
      review.addProperty("commit_id", head);
      review.addProperty("event", event);
      review.addProperty("body", SyncedComments.markFromGerrit(join(header, body), messageId));
      JsonArray reviewCommentArray = new JsonArray();
      reviewComments.values().forEach(reviewCommentArray::add);
      review.add("comments", reviewCommentArray);
      JsonObject posted;
      try {
        posted =
            api.request(repository, "POST", pullPath(repository, number) + "/reviews", review)
                .getAsJsonObject();
      } catch (GitHubApiException e) {
        if (e.getStatus() != 422 || event.equals("COMMENT")) {
          throw e;
        }
        // GitHub does not let the App approve or request changes on pull requests it opened.
        LOG.info(
            "Cannot {} pull request {} of {}: commenting instead", event, number, repository, e);
        review.addProperty("event", "COMMENT");
        posted =
            api.request(repository, "POST", pullPath(repository, number) + "/reviews", review)
                .getAsJsonObject();
      }
      long reviewId = posted.get("id").getAsLong();
      String state = posted.get("state").getAsString();
      if (state.equals("APPROVED") || state.equals("CHANGES_REQUESTED")) {
        voteReview = Optional.of(reviewId);
      }
      for (JsonElement element :
          api.request(
                  repository,
                  "GET",
                  pullPath(repository, number) + "/reviews/" + reviewId + "/comments?per_page=100",
                  null)
              .getAsJsonArray()) {
        JsonObject postedComment = element.getAsJsonObject();
        SyncedComments.gerritIdOf(postedComment.get("body").getAsString())
            .ifPresent(uuid -> newLinks.put(uuid, postedComment.get("id").getAsLong()));
      }
    } else if (!body.isEmpty()) {
      JsonObject comment = new JsonObject();
      comment.addProperty("body", SyncedComments.markFromGerrit(join(header, body), messageId));
      api.request(
          repository, "POST", "/repos/" + repository + "/issues/" + number + "/comments", comment);
    }

    for (HumanComment reply : replies) {
      JsonObject comment = new JsonObject();
      comment.addProperty(
          "body",
          SyncedComments.markFromGerrit(
              String.format(BotMessages.GERRIT_REPLY, authorReference, changeUrl, reply.message),
              reply.key.uuid));
      long id =
          api.request(
                  repository,
                  "POST",
                  pullPath(repository, number)
                      + "/comments/"
                      + links.gitHubIdOf(reply.parentUuid).get()
                      + "/replies",
                  comment)
              .getAsJsonObject()
              .get("id")
              .getAsLong();
      newLinks.put(reply.key.uuid, id);
    }

    Map<Long, Boolean> resolvedByGitHubId = new HashMap<>();
    for (HumanComment comment : comments) {
      Long id = newLinks.get(comment.key.uuid);
      // Review threads start unresolved on GitHub.
      if (id != null && (replies.contains(comment) || !comment.unresolved)) {
        resolvedByGitHubId.put(id, !comment.unresolved);
      }
    }
    resolveThreads(repository, number, resolvedByGitHubId);

    Optional<Long> newVoteReview = voteReview;
    if (!newLinks.isEmpty() || vote.isPresent()) {
      commentLinks.update(
          project,
          changeId,
          l -> {
            newLinks.forEach(l::link);
            if (vote.isPresent()) {
              l.removeVoteReview(author.get());
              newVoteReview.ifPresent(id -> l.setVoteReview(author.get(), id));
            }
          });
    }
  }

  /**
   * Resolves or unresolves the review threads of a pull request that review comments are in.
   *
   * @param resolvedByGitHubId whether the thread of each review comment, by ID, is resolved.
   */
  private void resolveThreads(String repository, int number, Map<Long, Boolean> resolvedByGitHubId)
      throws IOException {
    if (resolvedByGitHubId.isEmpty()) {
      return;
    }
    List<String> ownerAndName = Splitter.on('/').limit(2).splitToList(repository);
    String cursor = null;
    for (int page = 0; page < MAX_THREAD_PAGES; page++) {
      JsonObject variables = new JsonObject();
      variables.addProperty("owner", ownerAndName.get(0));
      variables.addProperty("name", ownerAndName.get(1));
      variables.addProperty("number", number);
      variables.addProperty("cursor", cursor);
      JsonObject threads =
          api.graphQl(repository, REVIEW_THREADS_QUERY, variables)
              .getAsJsonObject("repository")
              .getAsJsonObject("pullRequest")
              .getAsJsonObject("reviewThreads");
      for (JsonElement element : threads.getAsJsonArray("nodes")) {
        JsonObject thread = element.getAsJsonObject();
        for (JsonElement comment : thread.getAsJsonObject("comments").getAsJsonArray("nodes")) {
          Boolean resolved =
              resolvedByGitHubId.get(comment.getAsJsonObject().get("databaseId").getAsLong());
          if (resolved != null && resolved != thread.get("isResolved").getAsBoolean()) {
            JsonObject threadId = new JsonObject();
            threadId.addProperty("id", thread.get("id").getAsString());
            api.graphQl(
                repository,
                resolved ? RESOLVE_THREAD_MUTATION : UNRESOLVE_THREAD_MUTATION,
                threadId);
            break;
          }
        }
      }
      JsonObject pageInfo = threads.getAsJsonObject("pageInfo");
      if (!pageInfo.get("hasNextPage").getAsBoolean()) {
        return;
      }
      cursor = pageInfo.get("endCursor").getAsString();
    }
  }

  /**
   * Reads a review of a change: its message, which is named after the commit of the meta ref of the
   * change that it was written in, and its comments, which are the ones that this commit adds.
   *
   * @return the review, unless it was imported from GitHub.
   */
  private Optional<Review> read(Project.NameKey project, Change.Id changeId, ObjectId metaRevId)
      throws IOException {
    ChangeNotes notes = changeNotesFactory.createChecked(project, changeId);
    Optional<ChangeMessage> message =
        notes.getChangeMessages().stream()
            .filter(m -> m.getKey().uuid().equals(metaRevId.name()))
            .findFirst();
    if (message.isEmpty() || SyncedComments.isFromGitHub(message.get().getTag())) {
      return Optional.empty();
    }

    Set<String> added;
    try (Repository repo = repoManager.openRepository(project)) {
      added = addedCommentUuids(repo, metaRevId);
    }
    List<HumanComment> comments =
        notes.getHumanComments().values().stream()
            .filter(c -> added.contains(c.key.uuid))
            .sorted(
                Comparator.comparing((HumanComment c) -> c.key.filename)
                    .thenComparingInt(c -> c.lineNbr))
            .toList();
    return Optional.of(new Review(notes, message.get(), comments));
  }

  /**
   * Returns the UUIDs of the comments that a commit of the meta ref of a change adds, which are the
   * comments of the review it was written for, as the comments of each patch set are in a note of
   * its commit.
   */
  private static Set<String> addedCommentUuids(Repository repo, ObjectId metaCommit)
      throws IOException {
    Set<String> added = new HashSet<>();
    try (RevWalk walk = new RevWalk(repo);
        TreeWalk treeWalk = new TreeWalk(repo)) {
      RevCommit commit = walk.parseCommit(metaCommit);
      if (commit.getParentCount() == 0) {
        treeWalk.addTree(new EmptyTreeIterator());
      } else {
        treeWalk.addTree(walk.parseCommit(commit.getParent(0)).getTree());
      }
      treeWalk.addTree(commit.getTree());
      treeWalk.setRecursive(true);
      treeWalk.setFilter(TreeFilter.ANY_DIFF);
      while (treeWalk.next()) {
        Set<String> uuids = commentUuidsOf(repo, treeWalk.getObjectId(1));
        uuids.removeAll(commentUuidsOf(repo, treeWalk.getObjectId(0)));
        added.addAll(uuids);
      }
    }
    return added;
  }

  private static Set<String> commentUuidsOf(Repository repo, ObjectId note) throws IOException {
    Set<String> uuids = new HashSet<>();
    if (note.equals(ObjectId.zeroId())) {
      return uuids;
    }
    JsonElement json = JsonParser.parseString(new String(repo.open(note).getCachedBytes(), UTF_8));
    if (json.isJsonObject() && json.getAsJsonObject().has("comments")) {
      for (JsonElement comment : json.getAsJsonObject().getAsJsonArray("comments")) {
        uuids.add(comment.getAsJsonObject().getAsJsonObject("key").get("uuid").getAsString());
      }
    }
    return uuids;
  }

  /** Dismisses a review on a pull request, unless it is already dismissed or is not a vote. */
  private void dismiss(String repository, int number, long reviewId, String message)
      throws IOException {
    JsonObject dismissal = new JsonObject();
    dismissal.addProperty("message", message);
    dismissal.addProperty("event", "DISMISS");
    try {
      api.request(
          repository,
          "PUT",
          pullPath(repository, number) + "/reviews/" + reviewId + "/dismissals",
          dismissal);
    } catch (GitHubApiException e) {
      if (e.getStatus() != 422) {
        throw e;
      }
      LOG.info(
          "Cannot dismiss review {} of pull request {} of {}", reviewId, number, repository, e);
    }
  }

  /**
   * Returns the votes that a review changed, as Gerrit formats them in its messages, such as
   * Code-Review+2 and -Verified for removed votes.
   *
   * <p>Gerrit gives the previous vote of every label, which is null when the review did not change
   * it, and 0 when there was none.
   */
  @VisibleForTesting
  static String changedVotesOf(
      @Nullable Map<String, ApprovalInfo> oldApprovals, Map<String, ApprovalInfo> approvals) {
    if (oldApprovals == null) {
      return "";
    }
    List<String> votes = new ArrayList<>();
    for (Map.Entry<String, ApprovalInfo> oldApproval : oldApprovals.entrySet()) {
      if (oldApproval.getValue() == null || oldApproval.getValue().value == null) {
        continue;
      }
      ApprovalInfo approval = approvals.get(oldApproval.getKey());
      int value = approval == null || approval.value == null ? 0 : approval.value;
      votes.add(LabelVote.create(oldApproval.getKey(), (short) value).format());
    }
    Collections.sort(votes);
    return String.join(" ", votes);
  }

  /**
   * Returns the text that the reviewer wrote in the message of a review, which Gerrit stores along
   * with paragraphs of its own: the patch set and the votes, the votes copied to later patch sets,
   * and the count of comments.
   */
  static String textOf(String message) {
    List<String> text = new ArrayList<>();
    List<String> paragraphs = Splitter.onPattern("\n\n+").trimResults().splitToList(message);
    for (int i = 0; i < paragraphs.size(); i++) {
      String paragraph = paragraphs.get(i);
      if ((i == 0 && PATCH_SET_HEADER.matcher(paragraph).find())
          || paragraph.isEmpty()
          || paragraph.startsWith(COPIED_VOTES)
          || COMMENT_COUNT.matcher(paragraph).matches()) {
        continue;
      }
      text.add(paragraph);
    }
    return String.join("\n\n", text);
  }

  /**
   * Returns a review comment for GitHub for a comment on the lines of the head of the pull request,
   * if the lines are in its diff, or the last of them is.
   */
  private static Optional<JsonObject> placeOnLine(
      HumanComment comment, Map<String, DiffHunks> hunksByPath) {
    DiffHunks hunks = hunksByPath.get(comment.key.filename);
    if (hunks == null || comment.lineNbr <= 0 || comment.side < 0 || comment.side > 1) {
      return Optional.empty();
    }
    boolean left = comment.side == 0;
    int last = lastLineOf(comment);
    int first = comment.range != null ? Math.min(comment.range.startLine, last) : last;
    if (!hunks.contains(left, first, last)) {
      if (!hunks.contains(left, last, last)) {
        return Optional.empty();
      }
      first = last;
    }

    JsonObject reviewComment = new JsonObject();
    reviewComment.addProperty("path", comment.key.filename);
    reviewComment.addProperty("side", left ? "LEFT" : "RIGHT");
    reviewComment.addProperty("line", last);
    if (first < last) {
      reviewComment.addProperty("start_side", left ? "LEFT" : "RIGHT");
      reviewComment.addProperty("start_line", first);
    }
    reviewComment.addProperty(
        "body", SyncedComments.markFromGerrit(comment.message, comment.key.uuid));
    return Optional.of(reviewComment);
  }

  /** Returns the last line of a comment, which ranges end on when they end after it. */
  private static int lastLineOf(HumanComment comment) {
    if (comment.range == null) {
      return comment.lineNbr;
    }
    return comment.range.endChar == 0 && comment.range.endLine > comment.range.startLine
        ? comment.range.endLine - 1
        : comment.range.endLine;
  }

  /** Returns the text of a comment that cannot be on its lines on GitHub, quoting them. */
  private static String quoted(
      Repository repo, RevWalk walk, PatchSet patchSet, HumanComment comment) throws IOException {
    boolean magic = Patch.isMagic(comment.key.filename);
    String location =
        Patch.COMMIT_MSG.equals(comment.key.filename)
            ? BotMessages.GERRIT_LOCATION_COMMIT_MESSAGE
            : String.format(BotMessages.GERRIT_LOCATION_FILE, comment.key.filename);
    int first = 0;
    int last = 0;
    if (comment.lineNbr > 0) {
      first = comment.range != null ? comment.range.startLine : comment.lineNbr;
      last = Math.max(first, lastLineOf(comment));
      location =
          first == last
              ? String.format(BotMessages.GERRIT_LOCATION_LINE, location, last)
              : String.format(BotMessages.GERRIT_LOCATION_LINES, location, first, last);
      if (comment.side == 0) {
        location = String.format(BotMessages.GERRIT_LOCATION_BASE, location);
      }
    }
    StringBuilder text =
        new StringBuilder(
                String.format(BotMessages.GERRIT_LOCATION, location, comment.key.patchSetId))
            .append("\n\n");
    if (comment.lineNbr > 0) {
      if (!magic && patchSet != null) {
        List<String> lines = linesOf(repo, walk, patchSet, comment, first, last);
        for (String line : lines) {
          text.append("> ").append(line).append('\n');
        }
        if (!lines.isEmpty()) {
          text.append('\n');
        }
      }
    }
    return text.append(comment.message).toString();
  }

  private static List<String> linesOf(
      Repository repo, RevWalk walk, PatchSet patchSet, HumanComment comment, int first, int last)
      throws IOException {
    RevCommit commit = walk.parseCommit(patchSet.commitId());
    if (comment.side == 0) {
      if (commit.getParentCount() == 0) {
        return List.of();
      }
      commit = walk.parseCommit(commit.getParent(0));
    }
    try (TreeWalk treeWalk = TreeWalk.forPath(repo, comment.key.filename, commit.getTree())) {
      if (treeWalk == null) {
        return List.of();
      }
      RawText text = new RawText(repo.open(treeWalk.getObjectId(0)).getCachedBytes());
      List<String> lines = new ArrayList<>();
      for (int line = first; line <= last && line <= text.size(); line++) {
        lines.add(text.getString(line - 1));
      }
      return lines;
    }
  }

  private ObjectId treeOf(String repository, String commit) throws IOException {
    return ObjectId.fromString(
        api.request(repository, "GET", "/repos/" + repository + "/git/commits/" + commit, null)
            .getAsJsonObject()
            .getAsJsonObject("tree")
            .get("sha")
            .getAsString());
  }

  /** Returns the hunks of the diff of each file of a pull request that GitHub has a patch for. */
  private Map<String, DiffHunks> hunksOf(String repository, int number) throws IOException {
    Map<String, DiffHunks> hunksByPath = new HashMap<>();
    for (int page = 1; page <= MAX_FILE_PAGES; page++) {
      JsonArray files =
          api.request(
                  repository,
                  "GET",
                  pullPath(repository, number) + "/files?per_page=" + PAGE_SIZE + "&page=" + page,
                  null)
              .getAsJsonArray();
      for (JsonElement file : files) {
        JsonObject fileObject = file.getAsJsonObject();
        if (fileObject.has("patch")) {
          hunksByPath.put(
              fileObject.get("filename").getAsString(),
              DiffHunks.parse(fileObject.get("patch").getAsString()));
        }
      }
      if (files.size() < PAGE_SIZE) {
        break;
      }
    }
    return hunksByPath;
  }

  /** Returns how comments of an account mention its author: its GitHub user, or its name. */
  private String referenceOf(Account.Id account) throws IOException {
    Optional<String> login = gitHubAccounts.loginOf(account);
    if (login.isPresent()) {
      return "@" + login.get();
    }
    Optional<String> name =
        accountCache.get(account).map(AccountState::account).map(a -> a.fullName());
    return name.isPresent()
        ? String.format(BotMessages.GERRIT_REVIEWER_NAME, name.get())
        : String.format(BotMessages.GERRIT_REVIEWER_ACCOUNT, account);
  }

  private static String pullPath(String repository, int number) {
    return "/repos/" + repository + "/pulls/" + number;
  }

  private static String join(String header, List<String> body) {
    return body.isEmpty() ? header : header + "\n\n" + String.join("\n\n", body);
  }
}
