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

package com.googlesource.gerrit.plugins.github.oauth;

import com.google.common.util.concurrent.Striped;
import com.google.gerrit.entities.Account;
import com.google.gerrit.server.ServerInitiated;
import com.google.gerrit.server.account.AccountCache;
import com.google.gerrit.server.account.AccountState;
import com.google.gerrit.server.account.AccountsUpdate;
import com.google.gerrit.server.account.externalids.ExternalId;
import com.google.gerrit.server.account.externalids.ExternalIdFactory;
import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.Singleton;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.locks.Lock;
import org.eclipse.jgit.errors.ConfigInvalidException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The GitHub tokens of users, stored encrypted in their GitHub external IDs.
 *
 * <p>Tokens are refreshed when they are about to expire, and stored again, as refresh tokens can
 * only be used once.
 */
@Singleton
public class GitHubUserTokens {
  private static final Logger log = LoggerFactory.getLogger(GitHubUserTokens.class);

  public static final String EXTERNAL_ID_PREFIX =
      ExternalId.SCHEME_EXTERNAL + ":" + OAuthWebFilter.GITHUB_EXT_ID;

  /** How long a token must remain valid for, before it is refreshed. */
  static final Duration RENEWAL = Duration.ofMinutes(5);

  /**
   * Refreshes of the token of a user, by user name.
   *
   * <p>Static as this class is instantiated by both Gerrit, for the login filter, and the plugin.
   */
  private static final Striped<Lock> refreshes = Striped.lock(64);

  private final AccountCache accountCache;
  private final Provider<AccountsUpdate> accountsUpdateProvider;
  private final ExternalIdFactory externalIdFactory;
  private final OAuthTokenCipher cipher;
  private final OAuthProtocol oauth;

  @Inject
  GitHubUserTokens(
      AccountCache accountCache,
      @ServerInitiated Provider<AccountsUpdate> accountsUpdateProvider,
      ExternalIdFactory externalIdFactory,
      OAuthTokenCipher cipher,
      OAuthProtocol oauth) {
    this.accountCache = accountCache;
    this.accountsUpdateProvider = accountsUpdateProvider;
    this.externalIdFactory = externalIdFactory;
    this.cipher = cipher;
    this.oauth = oauth;
  }

  /** Returns the key of the GitHub external ID that stores a token. */
  public String toExternalIdKey(GitHubUserToken token) throws CipherException {
    return OAuthWebFilter.GITHUB_EXT_ID + cipher.encrypt(token.encode());
  }

  /**
   * Returns the token of a user, refreshed if it is about to expire.
   *
   * @return the token, or empty if the user has none, as it never logged in with GitHub.
   * @throws IOException if the token could not be refreshed, for example as its refresh token
   *     expired, in which case the user has to log in again.
   */
  public Optional<GitHubUserToken> get(String username) throws IOException {
    Lock lock = refreshes.get(username);
    lock.lock();
    try {
      Optional<AccountState> account = accountCache.getByUsername(username);
      Optional<ExternalId> externalId = account.flatMap(GitHubUserTokens::findExternalId);
      if (externalId.isEmpty()) {
        return Optional.empty();
      }
      GitHubUserToken token =
          GitHubUserToken.decode(
              cipher.decrypt(externalId.get().key().get().substring(EXTERNAL_ID_PREFIX.length())));
      if (!token.needsRefresh(RENEWAL)) {
        return Optional.of(token);
      }
      return Optional.of(refresh(account.get().account().id(), externalId.get(), token));
    } finally {
      lock.unlock();
    }
  }

  /**
   * Stores a new token of a user, issued as it logged in, so that the token is refreshed from now
   * on rather than the one stored before.
   *
   * <p>Users who do not have an account yet are left alone, as Gerrit stores their token when it
   * creates their account.
   */
  public void save(String username, GitHubUserToken token) throws IOException {
    Lock lock = refreshes.get(username);
    lock.lock();
    try {
      Optional<AccountState> account = accountCache.getByUsername(username);
      if (account.isPresent()) {
        store(
            "Store GitHub token",
            account.get().account().id(),
            findExternalId(account.get()),
            token);
      }
    } finally {
      lock.unlock();
    }
  }

  private GitHubUserToken refresh(
      Account.Id accountId, ExternalId externalId, GitHubUserToken token) throws IOException {
    log.debug("Refreshing the GitHub token of account {}", accountId);
    GitHubUserToken refreshed =
        GitHubUserToken.issued(oauth.refreshAccessToken(token.refreshToken()), Instant.now());
    store("Refresh GitHub token", accountId, Optional.of(externalId), refreshed);
    return refreshed;
  }

  private void store(
      String message, Account.Id accountId, Optional<ExternalId> externalId, GitHubUserToken token)
      throws IOException {
    ExternalId newExternalId =
        externalIdFactory.create(ExternalId.SCHEME_EXTERNAL, toExternalIdKey(token), accountId);
    try {
      accountsUpdateProvider
          .get()
          .update(
              message,
              accountId,
              u -> {
                externalId.ifPresent(u::deleteExternalId);
                u.addExternalId(newExternalId);
              });
    } catch (ConfigInvalidException e) {
      throw new IOException("Cannot store the GitHub token of " + accountId, e);
    }
  }

  public static Optional<ExternalId> findExternalId(AccountState account) {
    return account.externalIds().stream()
        .filter(id -> id.key().get().startsWith(EXTERNAL_ID_PREFIX))
        .findFirst();
  }
}
