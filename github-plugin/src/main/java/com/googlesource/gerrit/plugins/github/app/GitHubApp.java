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

package com.googlesource.gerrit.plugins.github.app;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.util.concurrent.UncheckedExecutionException;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.GitHubConfig;
import com.googlesource.gerrit.plugins.github.oauth.GitHubHttpConnector;
import java.io.IOException;
import java.net.URL;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.kohsuke.github.GHAppInstallation;
import org.kohsuke.github.GHAppInstallationToken;
import org.kohsuke.github.GHFileNotFoundException;
import org.kohsuke.github.GHRepository;
import org.kohsuke.github.GHTargetType;
import org.kohsuke.github.GHUser;
import org.kohsuke.github.GitHub;
import org.kohsuke.github.GitHubBuilder;
import org.kohsuke.github.authorization.AuthorizationProvider;

/**
 * The GitHub App that the plugin acts as on GitHub.
 *
 * <p>The App acts on a repository through its installation on the owner of the repository, with
 * installation tokens that are cached until shortly before they expire.
 */
@Singleton
public class GitHubApp {
  /** The user name to authenticate to Git with installation tokens. */
  public static final String GIT_USERNAME = "x-access-token";

  private static final Duration TOKEN_RENEWAL = Duration.ofMinutes(5);
  private static final Duration INSTALLATION_CACHE_EXPIRY = Duration.ofMinutes(10);

  private final GitHubConfig config;
  private final GitHubHttpConnector connector;
  private final GitHub appHub;
  private final LoadingCache<String, Long> installationIdByRepository;
  private final Map<Long, GHAppInstallationToken> tokenByInstallationId = new ConcurrentHashMap<>();
  private volatile URL htmlUrl;
  private volatile String slug;

  @Inject
  GitHubApp(GitHubConfig config, GitHubHttpConnector connector) throws IOException {
    this.config = config;
    this.connector = connector;
    this.appHub = newHub(GitHubAppJwt.fromPemFile(config.appId, config.appPrivateKey));
    this.installationIdByRepository =
        CacheBuilder.newBuilder()
            .expireAfterWrite(INSTALLATION_CACHE_EXPIRY)
            .build(
                new CacheLoader<String, Long>() {
                  @Override
                  public Long load(String repository) throws IOException {
                    String[] ownerAndName = repository.split("/", 2);
                    return appHub
                        .getApp()
                        .getInstallationByRepository(ownerAndName[0], ownerAndName[1])
                        .getId();
                  }
                });
  }

  /**
   * Lists the repositories of an owner that the App is installed on, as the App.
   *
   * @param isUser whether the owner is a user, rather than an organization.
   * @return the repositories, or none if the App is not installed on the owner.
   */
  public Iterable<GHRepository> listRepositories(String owner, boolean isUser, int pageSize)
      throws IOException {
    GHAppInstallation installation;
    try {
      installation =
          isUser
              ? appHub.getApp().getInstallationByUser(owner)
              : appHub.getApp().getInstallationByOrganization(owner);
    } catch (GHFileNotFoundException e) {
      return List.of();
    }
    long installationId = installation.getId();
    return newHub(() -> "token " + getInstallationToken(installationId, TOKEN_RENEWAL))
        .getInstallation()
        .listRepositories()
        .withPageSize(pageSize);
  }

  /**
   * Returns the GitHub API as each installation of the App on an organization, by login of the
   * organization.
   */
  public Map<String, GitHub> getOrganisationHubs() throws IOException {
    Map<String, GitHub> hubs = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    for (GHAppInstallation installation : appHub.getApp().listInstallations()) {
      if (installation.getTargetType() == GHTargetType.ORGANIZATION) {
        long installationId = installation.getId();
        hubs.put(
            installation.getAccount().getLogin(),
            newHub(() -> "token " + getInstallationToken(installationId, TOKEN_RENEWAL)));
      }
    }
    return hubs;
  }

  /** Returns the page of the App on GitHub, from which it is installed on repositories. */
  public URL getHtmlUrl() throws IOException {
    if (htmlUrl == null) {
      htmlUrl = appHub.getApp().getHtmlUrl();
    }
    return htmlUrl;
  }

  /** Returns whether a GitHub user is the App itself, as the author of comments for example. */
  public boolean isApp(GHUser user) throws IOException {
    return isApp(user.getLogin(), user.getType());
  }

  /**
   * Returns whether a GitHub user is the App itself.
   *
   * @param type the type of the user, such as User or Bot.
   */
  public boolean isApp(String login, String type) throws IOException {
    if (slug == null) {
      slug = appHub.getApp().getSlug();
    }
    return "Bot".equals(type) && (slug + "[bot]").equals(login);
  }

  /** Returns the GitHub API as the installation of the App that has access to a repository. */
  public GitHub getHub(String repository) throws IOException {
    long installationId = getInstallationId(repository);
    return newHub(() -> "token " + getInstallationToken(installationId, TOKEN_RENEWAL));
  }

  /** Returns a repository, as the installation of the App that has access to it. */
  public GHRepository getRepository(String repository) throws IOException {
    return getHub(repository).getRepository(repository);
  }

  /** Returns credentials to fetch from and push to a repository with Git. */
  public CredentialsProvider getCredentialsProvider(String repository) throws IOException {
    return new UsernamePasswordCredentialsProvider(
        GIT_USERNAME, getInstallationToken(getInstallationId(repository), TOKEN_RENEWAL));
  }

  /**
   * Returns a token of the installation that has access to a repository, for Git clients that
   * cannot ask for a new token on their own, such as replication.
   *
   * @param minimumValidity how long the token must remain valid for at least.
   */
  public String getInstallationToken(String repository, Duration minimumValidity)
      throws IOException {
    return getInstallationToken(getInstallationId(repository), minimumValidity);
  }

  private long getInstallationId(String repository) throws IOException {
    try {
      return installationIdByRepository.get(repository);
    } catch (ExecutionException | UncheckedExecutionException e) {
      throw new IOException(
          "GitHub App is not installed with access to repository " + repository, e.getCause());
    }
  }

  private String getInstallationToken(long installationId, Duration minimumValidity)
      throws IOException {
    GHAppInstallationToken token = tokenByInstallationId.get(installationId);
    if (token == null
        || token.getExpiresAt().toInstant().isBefore(Instant.now().plus(minimumValidity))) {
      token = appHub.getApp().getInstallationById(installationId).createToken().create();
      tokenByInstallationId.put(installationId, token);
    }
    return token.getToken();
  }

  private GitHub newHub(AuthorizationProvider authorization) throws IOException {
    return new GitHubBuilder()
        .withEndpoint(config.gitHubApiUrl)
        .withAuthorizationProvider(authorization)
        .withConnector(connector)
        .build();
  }
}
