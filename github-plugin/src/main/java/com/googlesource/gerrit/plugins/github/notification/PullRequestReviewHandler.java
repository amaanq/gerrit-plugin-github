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

package com.googlesource.gerrit.plugins.github.notification;

import com.google.inject.Inject;
import com.googlesource.gerrit.plugins.github.app.GitHubApp;
import com.googlesource.gerrit.plugins.github.comments.GitHubCommentEditor;
import com.googlesource.gerrit.plugins.github.comments.GitHubCommentImporter;
import com.googlesource.gerrit.plugins.github.comments.SyncedComments;
import java.io.IOException;
import java.util.Locale;
import org.kohsuke.github.GHPullRequestReviewState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles the reviews submitted on pull requests, including the ones that replies to review
 * comments are submitted as, which are imported into the changes of the pull requests with their
 * comments.
 */
class PullRequestReviewHandler implements WebhookEventHandler<PullRequestReviewHandler.Payload> {
  private static final Logger LOG = LoggerFactory.getLogger(PullRequestReviewHandler.class);

  /**
   * The parts of the payload of the event that are used, which github-api does not support all of,
   * such as the changes of edits.
   */
  static class Payload extends JsonPayload {
    static class Review {
      long id;
      String state;
      String body;
      User user;
    }

    Review review;
    PullRequest pullRequest;
    Changes changes;
  }

  private final GitHubApp gitHubApp;
  private final GitHubCommentImporter importer;
  private final GitHubCommentEditor editor;

  @Inject
  PullRequestReviewHandler(
      GitHubApp gitHubApp, GitHubCommentImporter importer, GitHubCommentEditor editor) {
    this.gitHubApp = gitHubApp;
    this.importer = importer;
    this.editor = editor;
  }

  @Override
  public boolean doAction(Payload payload) throws IOException {
    Payload.Review review = payload.review;
    if (gitHubApp.isApp(review.user.login, review.user.type)
        || SyncedComments.isFromGerrit(review.body)) {
      return true;
    }

    String repository = payload.repository.fullName;
    int number = payload.pullRequest.number;
    try {
      switch (payload.action) {
        case "submitted" ->
            importer.importReview(
                repository,
                number,
                review.user.login,
                review.id,
                GHPullRequestReviewState.valueOf(review.state.toUpperCase(Locale.ROOT)),
                review.body);
        case "edited" -> {
          if (payload.changes != null && payload.changes.body != null) {
            editor.editReview(
                repository, number, review.id, payload.changes.body.from, review.body);
          }
        }
        default -> {}
      }
      return true;
    } catch (Exception e) {
      LOG.error(
          "Cannot import {} review {} of pull request {} of {}",
          payload.action,
          review.id,
          payload.pullRequest.number,
          payload.repository.fullName,
          e);
      return false;
    }
  }

  @Override
  public Class<Payload> getPayloadType() {
    return Payload.class;
  }
}
