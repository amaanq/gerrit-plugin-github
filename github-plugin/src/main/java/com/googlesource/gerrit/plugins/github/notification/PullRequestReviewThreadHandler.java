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
import java.io.IOException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles the review threads of pull requests that are resolved or unresolved, which are resolved
 * or unresolved on the changes of the pull requests too.
 */
class PullRequestReviewThreadHandler
    implements WebhookEventHandler<PullRequestReviewThreadHandler.Payload> {
  private static final Logger LOG = LoggerFactory.getLogger(PullRequestReviewThreadHandler.class);

  /** The parts of the payload of the event that are used, which github-api does not support. */
  static class Payload {
    static class User {
      String login;
      String type;
    }

    static class Comment {
      long id;
    }

    static class Thread {
      List<Comment> comments;
    }

    static class PullRequest {
      int number;
    }

    static class Repository {
      String fullName;
    }

    String action;
    Thread thread;
    PullRequest pullRequest;
    Repository repository;
    User sender;
  }

  private final GitHubApp gitHubApp;
  private final GitHubCommentImporter importer;

  @Inject
  PullRequestReviewThreadHandler(GitHubApp gitHubApp, GitHubCommentImporter importer) {
    this.gitHubApp = gitHubApp;
    this.importer = importer;
  }

  @Override
  public boolean doAction(Payload payload) throws IOException {
    boolean resolved = "resolved".equals(payload.action);
    if (!resolved && !"unresolved".equals(payload.action)) {
      return true;
    }
    if (gitHubApp.isApp(payload.sender.login, payload.sender.type)) {
      return true;
    }

    try {
      importer.importThreadResolution(
          payload.repository.fullName,
          payload.pullRequest.number,
          payload.sender.login,
          payload.thread.comments.stream().map(c -> c.id).toList(),
          resolved);
      return true;
    } catch (Exception e) {
      LOG.error(
          "Cannot import resolution of thread of pull request {} of {}",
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
