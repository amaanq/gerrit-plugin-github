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

package com.googlesource.gerrit.plugins.github;

/**
 * The text that the plugin posts on GitHub and on Gerrit.
 *
 * <p>Each template is a {@link String#format} pattern with numbered arguments, as in {@code %1$s}.
 * A literal {@code %} has to be written as {@code %%}. Careful as the templates are in Markdown so
 * you may need to escape some characters.
 */
public final class BotMessages {
  private BotMessages() {}

  // Posted on pull requests on GitHub, as the GitHub App.

  /** Links a pull request to the change it was imported as: 1. the URL of the change. */
  public static final String PULL_REQUEST_IMPORTED =
      "This pull request is reviewed on Gerrit: %1$s";

  /**
   * Notes that the change of a pull request was merged: 1. the branch, 2. the merged commit, 3. the
   * URL of the change.
   */
  public static final String PULL_REQUEST_MERGED =
      "This pull request was merged into `%1$s` as %2$s through %3$s.";

  /** Notes that the change of a pull request was abandoned: 1. the URL of the change. */
  public static final String PULL_REQUEST_ABANDONED =
      "This pull request was closed as its change was abandoned: %1$s";

  /**
   * Notes that the change of a pull request was abandoned for a reason: 1. the URL of the change,
   * 2. the reason.
   */
  public static final String PULL_REQUEST_ABANDONED_WITH_REASON =
      "This pull request was closed as its change was abandoned: %1$s\n\n%2$s";

  /** Notes that the change of a pull request was restored: 1. the URL of the change. */
  public static final String PULL_REQUEST_RESTORED =
      "This pull request was reopened as its change was restored: %1$s";

  /**
   * Starts the comments of a review made on Gerrit, which follow it: 1. the reviewer, 2. the URL of
   * the change.
   */
  public static final String GERRIT_REVIEW = "%1$s commented on [Gerrit](%2$s):";

  /**
   * A reply made on Gerrit to a comment made on GitHub: 1. the author, 2. the URL of the change, 3.
   * the reply.
   */
  public static final String GERRIT_REPLY = "%1$s replied on [Gerrit](%2$s):\n\n%3$s";

  /** The votes of a review made on Gerrit, as in Code-Review+2: 1. the votes. */
  public static final String GERRIT_VOTES = "**%1$s**";

  /**
   * Dismisses the review that carried the vote of a reviewer when they change it on Gerrit: 1. the
   * reviewer, 2. the URL of the change.
   */
  public static final String GERRIT_VOTE_CHANGED = "%1$s changed their vote on [Gerrit](%2$s).";

  /**
   * Dismisses the review that carried the vote of a reviewer when they remove it on Gerrit: 1. the
   * reviewer, 2. the URL of the change.
   */
  public static final String GERRIT_VOTE_REMOVED = "%1$s removed their vote on [Gerrit](%2$s).";

  /** A reviewer on Gerrit without a GitHub user to mention: 1. their name. */
  public static final String GERRIT_REVIEWER_NAME = "**%1$s**";

  /** A reviewer on Gerrit without a GitHub user to mention, nor a name: 1. their account ID. */
  public static final String GERRIT_REVIEWER_ACCOUNT = "**Account %1$s**";

  /**
   * Starts a comment made on Gerrit that cannot be placed on its lines on GitHub, which is followed
   * by the lines it is on and by the comment: 1. where it is, such as {@link
   * #GERRIT_LOCATION_LINE}, 2. the number of its patch set.
   */
  public static final String GERRIT_LOCATION = "On %1$s of patch set %2$d:";

  /** Where a comment on a file is, for {@link #GERRIT_LOCATION}: 1. the path of the file. */
  public static final String GERRIT_LOCATION_FILE = "`%1$s`";

  /** Where a comment on the commit message is, for {@link #GERRIT_LOCATION}. */
  public static final String GERRIT_LOCATION_COMMIT_MESSAGE = "the commit message";

  /**
   * Where a comment on a line is, for {@link #GERRIT_LOCATION}: 1. its file, such as {@link
   * #GERRIT_LOCATION_FILE}, 2. the line.
   */
  public static final String GERRIT_LOCATION_LINE = "%1$s line %2$d";

  /**
   * Where a comment on lines is, for {@link #GERRIT_LOCATION}: 1. its file, such as {@link
   * #GERRIT_LOCATION_FILE}, 2. the first line, 3. the last line.
   */
  public static final String GERRIT_LOCATION_LINES = "%1$s lines %2$d-%3$d";

  /**
   * Where a comment on the base of a patch set is, for {@link #GERRIT_LOCATION}: 1. where it is in
   * the base, such as {@link #GERRIT_LOCATION_LINE}.
   */
  public static final String GERRIT_LOCATION_BASE = "%1$s of the base";

  // Posted on changes on Gerrit, by their owner, by the authors of comments made on GitHub, or by
  // the GitHub App on behalf of authors who cannot see the change.

  /** Notes that a pull request was imported: 1. the URL of the pull request, 2. its head. */
  public static final String CHANGE_IMPORTED = "Imported GitHub Pull Request %1$s at %2$s";

  /** Abandons the change of a pull request that was closed on GitHub. */
  public static final String CHANGE_PULL_REQUEST_CLOSED = "GitHub Pull Request closed";

  /** Restores the change of a pull request that was reopened on GitHub. */
  public static final String CHANGE_PULL_REQUEST_REOPENED = "GitHub Pull Request reopened";

  /** Marks the change of a pull request converted to a draft on GitHub as work in progress. */
  public static final String CHANGE_PULL_REQUEST_DRAFT = "GitHub Pull Request converted to draft";

  /** Marks the change of a pull request marked as ready for review on GitHub as ready too. */
  public static final String CHANGE_PULL_REQUEST_READY =
      "GitHub Pull Request marked as ready for review";

  /**
   * A comment made on GitHub, posted by the GitHub App on behalf of its author: 1. the GitHub login
   * of the author, 2. the comment.
   */
  public static final String GITHUB_COMMENT_ON_BEHALF = "@%1$s commented on GitHub:\n\n%2$s";

  /**
   * A review made on GitHub, posted by the GitHub App on behalf of its author: 1. the GitHub login
   * of the author, 2. the review.
   */
  public static final String GITHUB_REVIEW_ON_BEHALF = "@%1$s reviewed on GitHub:\n\n%2$s";

  /** Notes an approval on GitHub that cannot be a vote on Gerrit. */
  public static final String GITHUB_APPROVED = "Approved on GitHub.";

  /** Notes a request for changes on GitHub that cannot be a vote on Gerrit. */
  public static final String GITHUB_CHANGES_REQUESTED = "Requested changes on GitHub.";

  /**
   * A review comment made on GitHub on a file that is not in the change, in the message of its
   * review: 1. the path of the file, 2. the lines it is on, as {@link #GITHUB_QUOTED_LINE},
   * followed by the quoted lines, or nothing, 3. the comment.
   */
  public static final String GITHUB_COMMENT_ON_FILE = "On %1$s:\n\n%2$s%3$s";

  /**
   * Starts the quote of the line that a review comment made on GitHub is on, when it cannot be
   * placed on it: 1. the line.
   */
  public static final String GITHUB_QUOTED_LINE = "Line %1$d:";

  /**
   * Starts the quote of the lines that a review comment made on GitHub is on, when it cannot be
   * placed on them: 1. the first line, 2. the last line.
   */
  public static final String GITHUB_QUOTED_LINES = "Lines %1$d-%2$d:";

  /** Replies to a thread that was resolved on GitHub, to resolve it. */
  public static final String GITHUB_THREAD_RESOLVED = "Resolved.";

  /** Replies to a thread that was unresolved on GitHub, to unresolve it. */
  public static final String GITHUB_THREAD_UNRESOLVED = "Unresolved.";

  /**
   * Follows the text of a comment that was edited on GitHub.
   *
   * <p>Comments edited before this is changed keep the previous note, and editing them again adds
   * the new one after it.
   */
  public static final String GITHUB_EDITED = "*(edited on GitHub)*";

  /**
   * Follows the text of a comment made on GitHub that was too long for Gerrit.
   *
   * <p>Comments cut short before this is changed keep the previous note, and are no longer edited
   * when they are edited on GitHub.
   */
  public static final String GITHUB_CUT_SHORT = "*(cut short, see the rest on GitHub)*";

  /** Replaces the text of a comment that was deleted on GitHub. */
  public static final String GITHUB_DELETED = "*(deleted on GitHub)*";

  // Posted on changes on Gerrit by the GitHub App, with the result of GitHub Actions.

  /** Notes that the check run of a patch set passed: 1. the check, 2. the URL of the run. */
  public static final String CI_PASSED = "%1$s passed on GitHub Actions: %2$s";

  /**
   * Notes that the check run of a patch set did not pass: 1. the check, 2. its conclusion, 3. the
   * URL of the run.
   */
  public static final String CI_FAILED = "%1$s failed on GitHub Actions (%2$s): %3$s";

  /**
   * Notes that the check run of a patch set ended without passing or failing, such as when it was
   * cancelled: 1. the check, 2. its conclusion, 3. the URL of the run.
   */
  public static final String CI_STOPPED = "%1$s ended as %2$s on GitHub Actions: %3$s";

  /**
   * Follows the result of a patch set that changes a path that its workflows could be rewritten
   * through, which is not voted on: 1. the label, 2. the path.
   */
  public static final String CI_MANUAL =
      "This patch set changes `%2$s`, so %1$s has to be voted by hand.";

  /**
   * Notes that a patch set was not pushed for GitHub Actions to run on, as someone outside the
   * trusted group uploaded it or owns its change and it changes a path that its workflows could be
   * rewritten through: 1. the path.
   */
  public static final String CI_NOT_PUSHED =
      "GitHub Actions do not run on this patch set, as it changes `%1$s`. They run once a trusted"
          + " member uploads it as a change of their own.";

  // Shown to the user when Gerrit rejects a push.

  /**
   * Rejects a new patch set pushed on Gerrit to a change imported from a pull request: 1. the URL
   * of the pull request.
   */
  public static final String IMPORTED_CHANGE_REJECTED =
      "This change is imported from the GitHub pull request %1$s.  Edits to changes originating"
          + " from GitHub must be pushed to the pull request instead.";
}
