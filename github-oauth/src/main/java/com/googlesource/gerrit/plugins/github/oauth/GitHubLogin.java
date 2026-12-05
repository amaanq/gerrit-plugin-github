// Copyright (C) 2013 The Android Open Source Project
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

package com.googlesource.gerrit.plugins.github.oauth;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.io.IOException;
import java.io.Serializable;
import java.time.Instant;
import java.util.Collections;
import java.util.Set;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.kohsuke.github.GHMyself;
import org.kohsuke.github.GitHub;
import org.kohsuke.github.GitHubBuilder;
import org.kohsuke.github.HttpException;
import org.kohsuke.github.connector.GitHubConnector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class GitHubLogin implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final Logger log = LoggerFactory.getLogger(GitHubLogin.class);

  @Singleton
  public static class Provider extends HttpSessionProvider<GitHubLogin> {
    @Override
    public GitHubLogin get(HttpServletRequest request) {
      return super.get(request);
    }
  }

  private GitHubUserToken token;
  private String username;

  private String state;

  private final GitHubOAuthConfig config;
  private final GitHubConnector gitHubConnector;
  private final GitHubUserTokens userTokens;

  /**
   * Returns the token of the user, refreshed if it is about to expire.
   *
   * <p>The token is refreshed through the token stored for the user, rather than on its own, as
   * refreshing a token makes its refresh token unusable, including the copy stored for the user.
   */
  public GitHubUserToken getToken() throws IOException {
    if (token != null && username != null && token.needsRefresh(GitHubUserTokens.RENEWAL)) {
      token = userTokens.get(username).orElse(token);
    }
    return token;
  }

  public GHMyself getMyself() throws IOException {
    if (isLoggedIn()) {
      return new GitHubMyselfWrapper(getHub().getMyself());
    }
    return null;
  }

  public Set<String> getMyOrganisationsLogins(String username) throws IOException {
    if (isLoggedIn()) {
      try {
        return getHub().getMyOrganizations().keySet();
      } catch (HttpException httpException) {
        if (!httpException.getMessage().contains("You need at least")) {
          throw httpException;
        }
        log.info(
            "Cannot access organizations for user '{}': falling back to list of public"
                + " organisations",
            username);

        return getHub().getUserPublicOrganizations(username).keySet();
      }
    }
    return Collections.emptySet();
  }

  @Inject
  public GitHubLogin(
      GitHubOAuthConfig config, GitHubHttpConnector httpConnector, GitHubUserTokens userTokens) {
    this.config = config;
    this.userTokens = userTokens;
    this.gitHubConnector = httpConnector;
  }

  public boolean isLoggedIn() {
    return token != null;
  }

  public void login(HttpServletRequest request, HttpServletResponse response, OAuthProtocol oauth)
      throws IOException {

    log.debug("Login " + this);
    if (OAuthProtocol.isOAuthFinal(request)) {
      log.debug("Login-FINAL " + this);
      token = GitHubUserToken.issued(oauth.loginPhase2(request, response, state), Instant.now());
      username = getHub().getMyself().getLogin();
      userTokens.save(username, token);
      this.state = ""; // Make sure state is used only once

      if (isLoggedIn()) {
        log.debug("Login-SUCCESS " + this);
        response.sendRedirect(OAuthProtocol.getTargetUrl(request));
      }
    } else {
      log.debug("Login-PHASE1 " + this);
      state = oauth.loginPhase1(request, response);
    }
  }

  public void logout() {
    token = null;
    username = null;
  }

  /** Logs in as a user with its stored token. */
  public void login(String username, GitHubUserToken token) {
    log.debug("Logging in as {} with its stored token", username);
    this.username = username;
    this.token = token;
  }

  @Override
  public String toString() {
    return "GitHubLogin [username=" + username + ", token=" + token + "]";
  }

  public GitHub getHub() throws IOException {
    if (!isLoggedIn()) {
      return null;
    }
    return new GitHubBuilder()
        .withEndpoint(config.gitHubApiUrl)
        .withOAuthToken(getToken().accessToken())
        .withConnector(gitHubConnector)
        .build();
  }
}
