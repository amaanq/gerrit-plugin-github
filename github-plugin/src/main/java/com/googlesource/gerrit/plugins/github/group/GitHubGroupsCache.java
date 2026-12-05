// Copyright (C) 2014 The Android Open Source Project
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

package com.googlesource.gerrit.plugins.github.group;

import static com.googlesource.gerrit.plugins.github.group.CurrentUsernameProvider.CURRENT_USERNAME;
import static java.time.temporal.ChronoUnit.MINUTES;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.collect.ImmutableSet;
import com.google.gerrit.entities.AccountGroup.UUID;
import com.google.gerrit.server.account.AccountCache;
import com.google.gerrit.server.cache.CacheModule;
import com.google.inject.Inject;
import com.google.inject.Module;
import com.google.inject.Provider;
import com.google.inject.Singleton;
import com.google.inject.name.Named;
import com.google.inject.name.Names;
import com.googlesource.gerrit.plugins.github.app.GitHubApp;
import com.googlesource.gerrit.plugins.github.groups.OrganizationStructure;
import com.googlesource.gerrit.plugins.github.oauth.GitHubUserTokens;
import java.time.Duration;
import java.util.Collections;
import java.util.Map.Entry;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import org.kohsuke.github.GHFileNotFoundException;
import org.kohsuke.github.GHOrganization;
import org.kohsuke.github.GHTeam;
import org.kohsuke.github.GHUser;
import org.kohsuke.github.GitHub;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Singleton
public class GitHubGroupsCache {
  private static final Logger log = LoggerFactory.getLogger(GitHubGroupsCache.class);
  private static final String ORGS_CACHE_NAME = "groups";
  protected static final long GROUPS_CACHE_TTL_MINS = 60;
  public static final String EVERYONE_TEAM_NAME = "Everyone";

  /**
   * Loads the organizations and teams of a user as the GitHub App, which can only tell the members
   * of the organizations it is installed on.
   *
   * <p>Only accounts that signed in with GitHub belong to organizations and teams, as other
   * accounts may share their user name with an unrelated GitHub user.
   */
  public static class OrganisationLoader extends CacheLoader<String, OrganizationStructure> {
    private static final Logger logger = LoggerFactory.getLogger(OrganisationLoader.class);
    private final GitHubApp gitHubApp;
    private final AccountCache accountCache;

    @Inject
    public OrganisationLoader(GitHubApp gitHubApp, AccountCache accountCache) {
      this.gitHubApp = gitHubApp;
      this.accountCache = accountCache;
    }

    @Override
    public OrganizationStructure load(String username) throws Exception {
      OrganizationStructure orgsTeams = new OrganizationStructure();
      if (accountCache
          .getByUsername(username)
          .flatMap(GitHubUserTokens::findExternalId)
          .isEmpty()) {
        logger.debug(
            "'{}' did not sign in with GitHub: not a member of any organization", username);
        return orgsTeams;
      }

      for (Entry<String, GitHub> installation : gitHubApp.getOrganisationHubs().entrySet()) {
        String orgName = installation.getKey();
        GitHub hub = installation.getValue();
        GHUser user;
        try {
          user = hub.getUser(username);
        } catch (GHFileNotFoundException e) {
          logger.debug("'{}' is not a GitHub user", username);
          return orgsTeams;
        }
        GHOrganization organisation = hub.getOrganization(orgName);
        if (!organisation.hasMember(user)) {
          continue;
        }
        orgsTeams.put(orgName, EVERYONE_TEAM_NAME);
        for (GHTeam team : organisation.listTeams()) {
          if (team.hasMember(user)) {
            orgsTeams.put(orgName, team.getName());
          }
        }
      }

      logger.debug("GitHub user '{}' belongs to: {}", username, orgsTeams);
      return orgsTeams;
    }
  }

  public static Module module() {
    return new CacheModule() {
      @Override
      protected void configure() {
        bind(String.class)
            .annotatedWith(Names.named(CurrentUsernameProvider.CURRENT_USERNAME))
            .toProvider(CurrentUsernameProvider.class);
        persist(ORGS_CACHE_NAME, String.class, OrganizationStructure.class)
            .expireAfterWrite(Duration.of(GROUPS_CACHE_TTL_MINS, MINUTES))
            .loader(OrganisationLoader.class);
        bind(GitHubGroupsCache.class);
      }
    };
  }

  private final LoadingCache<String, OrganizationStructure> orgTeamsByUsername;
  private final Provider<String> usernameProvider;

  @Inject
  @VisibleForTesting
  public GitHubGroupsCache(
      @Named(ORGS_CACHE_NAME) LoadingCache<String, OrganizationStructure> byUsername,
      @Named(CURRENT_USERNAME) Provider<String> usernameProvider) {
    this.orgTeamsByUsername = byUsername;
    this.usernameProvider = usernameProvider;
  }

  /** Returns the GitHub organizations of a user that the GitHub App is installed on. */
  public Set<String> getOrganizationsForUser(String username) {
    try {
      return orgTeamsByUsername.get(username).keySet();
    } catch (ExecutionException e) {
      log.warn("Cannot get GitHub organisations for user '" + username + "'", e);
      return Collections.emptySet();
    }
  }

  Set<String> getOrganizationsForCurrentUser() throws ExecutionException {
    return orgTeamsByUsername.get(usernameProvider.get()).keySet();
  }

  Set<String> getTeamsForUser(String organizationName, String username) {
    try {
      return new ImmutableSet.Builder<String>()
          .addAll(orgTeamsByUsername.get(username).get(organizationName))
          .build();
    } catch (ExecutionException e) {
      log.warn(
          "Cannot get Teams membership for organisation '"
              + organizationName
              + "' and user '"
              + username
              + "'",
          e);
      return Collections.emptySet();
    }
  }

  Set<String> getTeamsForCurrentUser(String organizationName) {
    return getTeamsForUser(organizationName, usernameProvider.get());
  }

  public Set<UUID> getGroupsForUser(String username) {
    ImmutableSet.Builder<UUID> groupsBuilder = new ImmutableSet.Builder<>();
    for (String org : getOrganizationsForUser(username)) {
      groupsBuilder.add(GitHubOrganisationGroup.uuid(org));

      for (String team : getTeamsForUser(org, username)) {
        groupsBuilder.add(GitHubTeamGroup.uuid(GitHubOrganisationGroup.uuid(org), team));
      }
    }
    return groupsBuilder.build();
  }

  public void invalidateCurrentUserGroups() {
    orgTeamsByUsername.invalidate(usernameProvider.get());
  }
}
