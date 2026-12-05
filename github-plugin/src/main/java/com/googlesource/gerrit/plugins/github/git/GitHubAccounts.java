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

import com.google.gerrit.entities.Account;
import com.google.gerrit.server.account.AccountImporter;
import com.google.gerrit.server.account.externalids.ExternalId;
import com.google.gerrit.server.account.externalids.ExternalIds;
import com.google.gerrit.server.config.AuthConfig;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.io.IOException;
import java.util.Optional;
import org.eclipse.jgit.errors.ConfigInvalidException;

/**
 * The Gerrit accounts of GitHub users, which are linked to them through the external ID that users
 * signing in with GitHub are identified with.
 */
@Singleton
public class GitHubAccounts {
  private final ExternalIds externalIds;
  private final AuthConfig authConfig;
  private final AccountImporter accountImporter;

  @Inject
  GitHubAccounts(ExternalIds externalIds, AuthConfig authConfig, AccountImporter accountImporter) {
    this.externalIds = externalIds;
    this.authConfig = authConfig;
    this.accountImporter = accountImporter;
  }

  /** Returns the account of a GitHub user, registering one if the user has none yet. */
  public Account.Id getOrRegister(GitHubUser user) throws IOException, ConfigInvalidException {
    Optional<Account.Id> account = find(user.login);
    if (account.isPresent()) {
      return account.get();
    }
    return accountImporter.importAccount(user.login, user.name, user.email);
  }

  /** Returns the login of the GitHub user of an account, if it has one. */
  public Optional<String> loginOf(Account.Id account) throws IOException {
    return externalIds.byAccount(account, ExternalId.SCHEME_GERRIT).stream()
        .map(id -> id.key().id())
        .findFirst();
  }

  /** Returns the account of a GitHub user, if the user has one. */
  public Optional<Account.Id> find(String login) throws IOException {
    return externalIds
        .get(
            ExternalId.Key.create(
                ExternalId.SCHEME_GERRIT, login, authConfig.isUserNameCaseInsensitive()))
        .map(ExternalId::accountId);
  }
}
