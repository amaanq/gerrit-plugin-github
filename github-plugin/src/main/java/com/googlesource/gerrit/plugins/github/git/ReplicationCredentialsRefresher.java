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

import com.google.gerrit.extensions.events.LifecycleListener;
import com.google.gerrit.extensions.registration.DynamicItem;
import com.google.gerrit.server.git.WorkQueue;
import com.google.gerrit.server.securestore.SecureStore;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.app.GitHubApp;
import com.googlesource.gerrit.plugins.replication.api.ReplicationRemotesApi;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.eclipse.jgit.lib.Config;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Renews the installation tokens that repositories are replicated to GitHub with before they
 * expire.
 *
 * <p>The tokens are the passwords of the replication remotes that authenticate as the GitHub App.
 * They are stored in the secure store, which the replication plugin reads them from every time it
 * pushes, so new tokens are picked up without reloading the replication plugin.
 */
@Singleton
public class ReplicationCredentialsRefresher implements LifecycleListener, Runnable {
  private static final Logger LOG = LoggerFactory.getLogger(ReplicationCredentialsRefresher.class);

  static final Duration REFRESH_INTERVAL = Duration.ofMinutes(30);

  /** How long to wait for the replication plugin, which is loaded after this plugin. */
  private static final Duration REPLICATION_RETRY_DELAY = Duration.ofMinutes(1);

  /** How long the token of a remote must remain valid for, so that it outlives the next refresh. */
  static final Duration TOKEN_MINIMUM_VALIDITY = REFRESH_INTERVAL.plusMinutes(10);

  private final SecureStore secureStore;
  private final DynamicItem<ReplicationRemotesApi> replicationRemotesItem;
  private final GitHubApp gitHubApp;
  private final WorkQueue workQueue;

  private ScheduledFuture<?> refresh;

  @Inject
  ReplicationCredentialsRefresher(
      SecureStore secureStore,
      DynamicItem<ReplicationRemotesApi> replicationRemotesItem,
      GitHubApp gitHubApp,
      WorkQueue workQueue) {
    this.secureStore = secureStore;
    this.replicationRemotesItem = replicationRemotesItem;
    this.gitHubApp = gitHubApp;
    this.workQueue = workQueue;
  }

  @Override
  public void start() {
    refresh =
        workQueue
            .getDefaultQueue()
            .scheduleAtFixedRate(this, 0, REFRESH_INTERVAL.toMinutes(), TimeUnit.MINUTES);
  }

  @Override
  public void stop() {
    if (refresh != null) {
      refresh.cancel(false);
    }
  }

  @Override
  public void run() {
    ReplicationRemotesApi replicationRemotes = replicationRemotesItem.get();
    if (replicationRemotes == null) {
      LOG.debug("Replication plugin not loaded: renewing tokens later");
      @SuppressWarnings("unused")
      Future<?> possiblyIgnoredError =
          workQueue
              .getDefaultQueue()
              .schedule(this, REPLICATION_RETRY_DELAY.toSeconds(), TimeUnit.SECONDS);
      return;
    }
    for (SecureStore.EntryKey entry : secureStore.list()) {
      if (!entry.section.equals("remote")
          || !entry.name.equals("username")
          || !GitHubApp.GIT_USERNAME.equals(
              secureStore.get("remote", entry.subsection, "username"))) {
        continue;
      }
      refresh(replicationRemotes, entry.subsection);
    }
  }

  private void refresh(ReplicationRemotesApi replicationRemotes, String remoteName) {
    Config remoteConfig = replicationRemotes.get(remoteName);
    narrowPushRefSpecs(replicationRemotes, remoteConfig, remoteName);
    String[] projects = remoteConfig.getStringList("remote", remoteName, "projects");
    if (projects.length == 0) {
      LOG.warn("Replication remote {} has no projects: cannot renew its token", remoteName);
      return;
    }
    try {
      secureStore.set(
          "remote",
          remoteName,
          "password",
          gitHubApp.getInstallationToken(projects[0], TOKEN_MINIMUM_VALIDITY));
    } catch (Exception e) {
      LOG.error("Cannot renew the token of replication remote {}", remoteName, e);
    }
  }

  /**
   * Stops remotes that still replicate the refs that remotes used to replicate by default from
   * replicating the refs of Gerrit, such as changes.
   */
  private static void narrowPushRefSpecs(
      ReplicationRemotesApi replicationRemotes, Config remoteConfig, String remoteName) {
    Config update = new Config();
    update.setStringList(
        "remote",
        remoteName,
        "push",
        List.of(remoteConfig.getStringList("remote", remoteName, "push")));
    if (!ReplicationRemoteConfigBuilder.setDefaultPushRefSpecs(update, remoteName)) {
      return;
    }
    try {
      replicationRemotes.update(update);
      LOG.info("Replication remote {} now only replicates branches and tags", remoteName);
    } catch (IOException e) {
      LOG.error("Cannot narrow the refs that replication remote {} replicates", remoteName, e);
    }
  }

  @Override
  public String toString() {
    return "Renew GitHub App tokens of replication remotes";
  }
}
