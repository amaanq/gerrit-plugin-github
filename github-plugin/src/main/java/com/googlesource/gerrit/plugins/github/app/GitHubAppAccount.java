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

import com.google.common.base.Strings;
import com.google.gerrit.entities.Account;
import com.google.gerrit.server.account.AccountCache;
import com.google.gerrit.server.account.AccountState;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.GitHubConfig;

/**
 * The Gerrit account that the GitHub App acts as in Gerrit, configured by user name as
 * github.appAccount, for example to import pull requests notified by webhooks.
 */
@Singleton
public class GitHubAppAccount {
  private final GitHubConfig config;
  private final AccountCache accountCache;

  @Inject
  GitHubAppAccount(GitHubConfig config, AccountCache accountCache) {
    this.config = config;
    this.accountCache = accountCache;
  }

  /**
   * @throws IllegalStateException if github.appAccount is not configured, or is not the user name
   *     of an account.
   */
  public Account.Id getId() {
    if (Strings.isNullOrEmpty(config.appAccount)) {
      throw new IllegalStateException(GitHubConfig.CONF_SECTION + ".appAccount is not configured");
    }
    return accountCache
        .getByUsername(config.appAccount)
        .map(AccountState::account)
        .map(Account::id)
        .orElseThrow(
            () ->
                new IllegalStateException(
                    GitHubConfig.CONF_SECTION
                        + ".appAccount '"
                        + config.appAccount
                        + "' is not the user name of an account"));
  }
}
