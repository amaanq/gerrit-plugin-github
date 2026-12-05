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

import com.google.common.collect.Sets;
import com.google.gerrit.entities.Account;
import com.google.gerrit.entities.AccountGroup;
import com.google.gerrit.entities.InternalGroup;
import com.google.gerrit.extensions.events.LifecycleListener;
import com.google.gerrit.server.Sequences;
import com.google.gerrit.server.ServerInitiated;
import com.google.gerrit.server.account.AccountCache;
import com.google.gerrit.server.account.AccountState;
import com.google.gerrit.server.account.AccountsUpdate;
import com.google.gerrit.server.account.GroupCache;
import com.google.gerrit.server.account.ServiceUserClassifier;
import com.google.gerrit.server.account.externalids.ExternalId;
import com.google.gerrit.server.account.externalids.ExternalIdFactory;
import com.google.gerrit.server.group.db.GroupDelta;
import com.google.gerrit.server.group.db.GroupsUpdate;
import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.GitHubConfig;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Gerrit account that the GitHub App acts as in Gerrit, configured by user name as
 * github.appAccount, for example to import pull requests notified by webhooks.
 *
 * <p>The account is created when the plugin starts if it does not exist yet, as a member of the
 * Service Users group.
 */
@Singleton
public class GitHubAppAccount implements LifecycleListener {
  private static final Logger LOG = LoggerFactory.getLogger(GitHubAppAccount.class);
  private static final String FULL_NAME = "GitHub App";

  private final GitHubConfig config;
  private final AccountCache accountCache;
  private final Sequences sequences;
  private final Provider<AccountsUpdate> accountsUpdateProvider;
  private final ExternalIdFactory externalIdFactory;
  private final GroupCache groupCache;
  private final Provider<GroupsUpdate> groupsUpdateProvider;

  @Inject
  GitHubAppAccount(
      GitHubConfig config,
      AccountCache accountCache,
      Sequences sequences,
      @ServerInitiated Provider<AccountsUpdate> accountsUpdateProvider,
      ExternalIdFactory externalIdFactory,
      GroupCache groupCache,
      @ServerInitiated Provider<GroupsUpdate> groupsUpdateProvider) {
    this.config = config;
    this.accountCache = accountCache;
    this.sequences = sequences;
    this.accountsUpdateProvider = accountsUpdateProvider;
    this.externalIdFactory = externalIdFactory;
    this.groupCache = groupCache;
    this.groupsUpdateProvider = groupsUpdateProvider;
  }

  /**
   * @throws IllegalStateException if github.appAccount is not the user name of an account.
   */
  public Account.Id getId() {
    return find()
        .orElseThrow(
            () ->
                new IllegalStateException(
                    GitHubConfig.CONF_SECTION
                        + ".appAccount '"
                        + config.appAccount
                        + "' is not the user name of an account"));
  }

  @Override
  public void start() {
    if (find().isPresent()) {
      return;
    }
    try {
      Account.Id id = Account.id(sequences.nextAccountId());
      accountsUpdateProvider
          .get()
          .insert(
              "Create GitHub App account",
              id,
              u ->
                  u.setFullName(FULL_NAME)
                      .addExternalId(
                          externalIdFactory.create(
                              ExternalId.SCHEME_USERNAME, config.appAccount, id)));
      LOG.info("Created account {} for the GitHub App as '{}'", id, config.appAccount);

      Optional<InternalGroup> serviceUsers =
          groupCache.get(AccountGroup.nameKey(ServiceUserClassifier.SERVICE_USERS));
      if (serviceUsers.isEmpty()) {
        LOG.warn(
            "No {} group: the GitHub App account is not a service user",
            ServiceUserClassifier.SERVICE_USERS);
        return;
      }
      groupsUpdateProvider
          .get()
          .updateGroup(
              serviceUsers.get().getGroupUUID(),
              GroupDelta.builder()
                  .setMemberModification(members -> Sets.union(members, Set.of(id)))
                  .build());
    } catch (Exception e) {
      LOG.error("Cannot create the GitHub App account '{}'", config.appAccount, e);
    }
  }

  @Override
  public void stop() {}

  private Optional<Account.Id> find() {
    return accountCache
        .getByUsername(config.appAccount)
        .map(AccountState::account)
        .map(Account::id);
  }
}
