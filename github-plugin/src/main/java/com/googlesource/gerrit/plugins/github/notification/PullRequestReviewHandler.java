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
import com.googlesource.gerrit.plugins.github.comments.GitHubCommentImporter;
import com.googlesource.gerrit.plugins.github.comments.SyncedComments;
import java.io.IOException;
import org.kohsuke.github.GHEventPayload.PullRequestReview;
import org.kohsuke.github.GHPullRequestReview;
import org.kohsuke.github.GHUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles the reviews submitted on pull requests, including the ones that replies to review
 * comments are submitted as, which are imported into the changes of the pull requests with their
 * comments.
 */
class PullRequestReviewHandler implements WebhookEventHandler<PullRequestReview> {
  private static final Logger LOG = LoggerFactory.getLogger(PullRequestReviewHandler.class);

  private final GitHubApp gitHubApp;
  private final GitHubCommentImporter importer;

  @Inject
  PullRequestReviewHandler(GitHubApp gitHubApp, GitHubCommentImporter importer) {
    this.gitHubApp = gitHubApp;
    this.importer = importer;
  }

  @Override
  public boolean doAction(PullRequestReview payload) throws IOException {
    if (!"submitted".equals(payload.getAction())) {
      return true;
    }
    GHPullRequestReview review = payload.getReview();
    // The review only has the login of its author, and fetches the rest from GitHub, which the
    // offline payload cannot: the author is the sender of the event.
    GHUser author = payload.getSender();
    if (gitHubApp.isApp(author) || SyncedComments.isFromGerrit(review.getBody())) {
      return true;
    }

    try {
      importer.importReview(
          payload.getRepository().getFullName(),
          payload.getPullRequest().getNumber(),
          author.getLogin(),
          review.getId(),
          review.getState(),
          review.getBody());
      return true;
    } catch (Exception e) {
      LOG.error(
          "Cannot import review {} of pull request {} of {}",
          review.getId(),
          payload.getPullRequest().getNumber(),
          payload.getRepository().getFullName(),
          e);
      return false;
    }
  }

  @Override
  public Class<PullRequestReview> getPayloadType() {
    return PullRequestReview.class;
  }
}
