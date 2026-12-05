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

import com.google.gerrit.entities.Account;
import com.google.gerrit.entities.Change;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.api.GerritApi;
import com.google.gerrit.extensions.api.changes.ReviewInput;
import com.google.gerrit.extensions.restapi.AuthException;
import com.google.gerrit.extensions.restapi.RestApiException;
import com.google.gerrit.server.util.ManualRequestContext;
import com.google.gerrit.server.util.OneOffRequestContext;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.app.GitHubApp;
import com.googlesource.gerrit.plugins.github.app.GitHubAppAccount;
import com.googlesource.gerrit.plugins.github.git.GitHubAccounts;
import com.googlesource.gerrit.plugins.github.git.GitHubUser;
import com.googlesource.gerrit.plugins.github.git.PullRequestLinks;
import java.io.IOException;
import java.util.Optional;
import org.eclipse.jgit.errors.ConfigInvalidException;
import org.kohsuke.github.GHPullRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Imports the comments made on pull requests on GitHub into the changes that the pull requests are
 * imported as, as their authors.
 *
 * <p>The authors of comments get an account if they have none yet, which they use when they sign in
 * with GitHub later on. When the account of an author may not comment on the change, the comment is
 * imported as the GitHub App, mentioning its author.
 */
@Singleton
public class GitHubCommentImporter {
  private static final Logger LOG = LoggerFactory.getLogger(GitHubCommentImporter.class);

  private final GitHubApp gitHubApp;
  private final PullRequestLinks pullRequestLinks;
  private final GitHubAccounts gitHubAccounts;
  private final GitHubAppAccount appAccount;
  private final OneOffRequestContext requestContext;
  private final GerritApi gerritApi;

  @Inject
  GitHubCommentImporter(
      GitHubApp gitHubApp,
      PullRequestLinks pullRequestLinks,
      GitHubAccounts gitHubAccounts,
      GitHubAppAccount appAccount,
      OneOffRequestContext requestContext,
      GerritApi gerritApi) {
    this.gitHubApp = gitHubApp;
    this.pullRequestLinks = pullRequestLinks;
    this.gitHubAccounts = gitHubAccounts;
    this.appAccount = appAccount;
    this.requestContext = requestContext;
    this.gerritApi = gerritApi;
  }

  /**
   * Imports a comment on the conversation of a pull request as a message on its change.
   *
   * @param repository the repository of the pull request, as owner/name.
   * @param login the GitHub login of the author of the comment.
   */
  public void importConversationComment(
      String repository, int pullRequestNumber, String login, String body)
      throws IOException, RestApiException, ConfigInvalidException {
    Project.NameKey project = Project.nameKey(repository);
    GHPullRequest pr = gitHubApp.getRepository(repository).getPullRequest(pullRequestNumber);
    Optional<Change.Id> change = pullRequestLinks.changeOf(project, pr);
    if (change.isEmpty()) {
      LOG.debug(
          "Pull request {} of {} is not imported: ignoring comment", pullRequestNumber, repository);
      return;
    }

    ReviewInput review = new ReviewInput();
    review.message = body;
    review.tag = SyncedComments.GERRIT_TAG;
    post(project, change.get(), login, review);
  }

  /**
   * Posts a review on the current patch set of a change as the account of a GitHub user, or as the
   * GitHub App on behalf of the user if the account may not.
   */
  private void post(Project.NameKey project, Change.Id change, String login, ReviewInput review)
      throws IOException, RestApiException, ConfigInvalidException {
    Account.Id author =
        gitHubAccounts.getOrRegister(GitHubUser.of(gitHubApp.getHub(project.get()).getUser(login)));
    try (ManualRequestContext ctx = requestContext.openAs(author)) {
      gerritApi.changes().id(project.get(), change.get()).current().review(review);
      return;
    } catch (AuthException e) {
      LOG.info("{} may not comment on change {}: commenting as the GitHub App", login, change, e);
    }

    review.message = "@" + login + " commented on GitHub:\n\n" + review.message;
    review.labels = null;
    try (ManualRequestContext ctx = requestContext.openAs(appAccount.getId())) {
      gerritApi.changes().id(project.get(), change.get()).current().review(review);
    }
  }
}
