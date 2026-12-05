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
import org.kohsuke.github.GHEventPayload.IssueComment;
import org.kohsuke.github.GHIssueComment;
import org.kohsuke.github.GHUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Handles the comments made on issues, including the conversation of pull requests, which are
 * imported into the changes of the pull requests.
 */
class IssueCommentHandler implements WebhookEventHandler<IssueComment> {
  private static final Logger LOG = LoggerFactory.getLogger(IssueCommentHandler.class);

  private final GitHubApp gitHubApp;
  private final GitHubCommentImporter importer;
  private final GitHubCommentEditor editor;

  @Inject
  IssueCommentHandler(
      GitHubApp gitHubApp, GitHubCommentImporter importer, GitHubCommentEditor editor) {
    this.gitHubApp = gitHubApp;
    this.importer = importer;
    this.editor = editor;
  }

  @Override
  public boolean doAction(IssueComment payload) throws IOException {
    if (!payload.getIssue().isPullRequest()) {
      return true;
    }
    GHIssueComment comment = payload.getComment();
    GHUser author = comment.getUser();
    if (gitHubApp.isApp(author) || SyncedComments.isFromGerrit(comment.getBody())) {
      return true;
    }

    String repository = payload.getRepository().getFullName();
    int number = payload.getIssue().getNumber();
    try {
      switch (payload.getAction()) {
        case "created" ->
            importer.importConversationComment(
                repository, number, author.getLogin(), comment.getId(), comment.getBody());
        case "edited" -> {
          if (payload.getChanges() != null && payload.getChanges().getBody() != null) {
            editor.editConversationComment(
                repository,
                number,
                comment.getId(),
                payload.getChanges().getBody().getFrom(),
                comment.getBody());
          }
        }
        case "deleted" ->
            editor.editConversationComment(
                repository, number, comment.getId(), comment.getBody(), null);
        default -> {}
      }
      return true;
    } catch (Exception e) {
      LOG.error(
          "Cannot import {} comment {} of pull request {} of {}",
          payload.getAction(),
          comment.getId(),
          payload.getIssue().getNumber(),
          payload.getRepository().getFullName(),
          e);
      return false;
    }
  }

  @Override
  public Class<IssueComment> getPayloadType() {
    return IssueComment.class;
  }
}
