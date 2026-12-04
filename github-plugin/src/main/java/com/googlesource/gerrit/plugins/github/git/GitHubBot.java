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

package com.googlesource.gerrit.plugins.github.git;

import com.google.common.base.Strings;
import com.google.gerrit.entities.Project;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.GitHubConfig;
import com.googlesource.gerrit.plugins.github.oauth.GitHubLogin;
import com.googlesource.gerrit.plugins.github.oauth.UserScopedProvider;
import java.io.IOException;
import java.util.Optional;
import org.kohsuke.github.GHPullRequest;
import org.kohsuke.github.GitHub;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The GitHub identity that the plugin acts as on its own behalf, for example to keep pull requests
 * in sync with their changes: the webhook user, regardless of the Gerrit user that triggered the
 * action.
 */
@Singleton
public class GitHubBot {
  private static final Logger LOG = LoggerFactory.getLogger(GitHubBot.class);

  private final GitHubConfig config;
  private final UserScopedProvider<GitHubLogin> loginProvider;

  @Inject
  GitHubBot(GitHubConfig config, UserScopedProvider<GitHubLogin> loginProvider) {
    this.config = config;
    this.loginProvider = loginProvider;
  }

  /**
   * Returns the GitHub API as the webhook user, or empty if no webhook user is configured or the
   * webhook user cannot log in to GitHub.
   */
  public Optional<GitHub> getHub() throws IOException {
    if (Strings.isNullOrEmpty(config.webhookUser)) {
      LOG.debug("No webhookUser defined: not acting on GitHub");
      return Optional.empty();
    }
    GitHubLogin login = loginProvider.get(config.webhookUser);
    if (login == null || !login.isLoggedIn()) {
      LOG.error("Cannot login to GitHub as webhookUser {}", config.webhookUser);
      return Optional.empty();
    }
    return Optional.of(login.getHub());
  }

  /** Returns a pull request of the GitHub repository of a project, as the webhook user. */
  public Optional<GHPullRequest> getPullRequest(Project.NameKey project, int number)
      throws IOException {
    Optional<GitHub> hub = getHub();
    if (hub.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(hub.get().getRepository(project.get()).getPullRequest(number));
  }
}
