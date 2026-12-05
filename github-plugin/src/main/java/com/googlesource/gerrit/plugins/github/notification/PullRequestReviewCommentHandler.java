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
import com.googlesource.gerrit.plugins.github.comments.SyncedComments;
import java.io.IOException;
import org.kohsuke.github.GHEventPayload.PullRequestReviewComment;
import org.kohsuke.github.GHPullRequestReviewComment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles the review comments of pull requests that are edited or deleted, which are edited on the
 * changes of the pull requests too.
 *
 * <p>Review comments that are created are imported along with the review they are submitted with.
 */
class PullRequestReviewCommentHandler implements WebhookEventHandler<PullRequestReviewComment> {
  private static final Logger LOG = LoggerFactory.getLogger(PullRequestReviewCommentHandler.class);

  private final GitHubApp gitHubApp;
  private final GitHubCommentEditor editor;

  @Inject
  PullRequestReviewCommentHandler(GitHubApp gitHubApp, GitHubCommentEditor editor) {
    this.gitHubApp = gitHubApp;
    this.editor = editor;
  }

  @Override
  public boolean doAction(PullRequestReviewComment payload) throws IOException {
    GHPullRequestReviewComment comment = payload.getComment();
    // The comment only has the login of its author, and fetches the rest from GitHub, which the
    // offline payload cannot: comments of the App are told apart by the sender of the event.
    if (gitHubApp.isApp(payload.getSender()) || SyncedComments.isFromGerrit(comment.getBody())) {
      return true;
    }

    String repository = payload.getRepository().getFullName();
    int number = payload.getPullRequest().getNumber();
    try {
      switch (payload.getAction()) {
        case "edited" -> {
          if (payload.getChanges() != null && payload.getChanges().getBody() != null) {
            editor.editReviewComment(
                repository,
                number,
                comment.getId(),
                comment.getPullRequestReviewId(),
                payload.getChanges().getBody().getFrom(),
                comment.getBody());
          }
        }
        case "deleted" ->
            editor.editReviewComment(
                repository,
                number,
                comment.getId(),
                comment.getPullRequestReviewId(),
                comment.getBody(),
                null);
        default -> {}
      }
      return true;
    } catch (Exception e) {
      LOG.error(
          "Cannot import {} review comment {} of pull request {} of {}",
          payload.getAction(),
          comment.getId(),
          number,
          repository,
          e);
      return false;
    }
  }

  @Override
  public Class<PullRequestReviewComment> getPayloadType() {
    return PullRequestReviewComment.class;
  }
}
