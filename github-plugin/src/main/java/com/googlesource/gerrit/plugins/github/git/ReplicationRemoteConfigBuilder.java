// Copyright (C) 2024 The Android Open Source Project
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
import com.google.common.collect.ImmutableList;
import com.google.gerrit.extensions.registration.DynamicItem;
import com.google.inject.Inject;
import com.googlesource.gerrit.plugins.github.GitHubURL;
import com.googlesource.gerrit.plugins.github.app.GitHubApp;
import com.googlesource.gerrit.plugins.replication.api.ReplicationRemotesApi;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.eclipse.jgit.lib.Config;

/**
 * Builds the replication remote that a repository is replicated to GitHub with.
 *
 * <p>Repositories are replicated as the GitHub App, with one remote for each owner of repositories,
 * as the App has one installation for each. The password of the remote is a token of the
 * installation, which {@link ReplicationCredentialsRefresher} renews before it expires.
 */
class ReplicationRemoteConfigBuilder {
  /**
   * The refs to replicate: branches and tags, leaving out the refs that only make sense in Gerrit,
   * such as changes.
   */
  static final ImmutableList<String> PUSH_REFSPECS =
      ImmutableList.of("refs/heads/*:refs/heads/*", "refs/tags/*:refs/tags/*");

  /** The refs that remotes replicated before, which included the refs of Gerrit. */
  private static final ImmutableList<String> FORMER_PUSH_REFSPECS =
      ImmutableList.of("refs/*:refs/*");

  private final String gitHubUrl;
  private final GitHubApp gitHubApp;
  private final DynamicItem<ReplicationRemotesApi> replicationConfigItem;

  @Inject
  ReplicationRemoteConfigBuilder(
      DynamicItem<ReplicationRemotesApi> replicationRemotesItem,
      GitHubApp gitHubApp,
      @GitHubURL String gitHubUrl) {
    this.gitHubUrl = gitHubUrl;
    this.gitHubApp = gitHubApp;
    this.replicationConfigItem = replicationRemotesItem;
  }

  /**
   * @param repositoryName the name of the repository, which is the same on Gerrit and on GitHub.
   */
  Config build(String repositoryName) throws IOException {
    String remoteName = repositoryName.substring(0, repositoryName.indexOf('/'));
    Config remoteConfig = replicationConfigItem.get().get(remoteName);

    remoteConfig.setString("remote", remoteName, "username", GitHubApp.GIT_USERNAME);
    remoteConfig.setString(
        "remote",
        remoteName,
        "password",
        gitHubApp.getInstallationToken(
            repositoryName, ReplicationCredentialsRefresher.TOKEN_MINIMUM_VALIDITY));

    setRemoteConfigIfNotSet(remoteConfig, remoteName, "url", gitHubUrl + "/${name}.git");

    List<String> projects =
        new ArrayList<>(List.of(remoteConfig.getStringList("remote", remoteName, "projects")));
    if (!projects.contains(repositoryName)) {
      projects.add(repositoryName);
    }
    remoteConfig.setStringList("remote", remoteName, "projects", projects);
    setDefaultPushRefSpecs(remoteConfig, remoteName);

    return remoteConfig;
  }

  /**
   * Sets the refs that a remote replicates if they are not set, or if they are the ones that
   * remotes used to replicate by default.
   *
   * @return whether the refs were set.
   */
  static boolean setDefaultPushRefSpecs(Config remoteConfig, String remoteName) {
    List<String> push = List.of(remoteConfig.getStringList("remote", remoteName, "push"));
    if (!push.isEmpty() && !push.equals(FORMER_PUSH_REFSPECS)) {
      return false;
    }
    remoteConfig.setStringList("remote", remoteName, "push", PUSH_REFSPECS);
    return true;
  }

  private static void setRemoteConfigIfNotSet(
      Config remoteConfig, String remoteName, String key, String value) {
    String existingValue = remoteConfig.getString("remote", remoteName, key);
    if (Strings.isNullOrEmpty(existingValue)) {
      remoteConfig.setString("remote", remoteName, key, value);
    }
  }
}
