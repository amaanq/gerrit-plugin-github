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

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gerrit.extensions.registration.DynamicItem;
import com.googlesource.gerrit.plugins.github.app.GitHubApp;
import com.googlesource.gerrit.plugins.replication.api.ReplicationRemotesApi;
import org.eclipse.jgit.lib.Config;
import org.junit.Test;

public class ReplicationRemoteConfigBuilderTest {
  private final String owner = "test-org";
  private final String repoName = "test-org/test-repo";
  private final String token = "myHighlySecretToken";
  private final String gitHubUrl = "htpps://github.com";

  @Test
  public void shouldBuildConfig() throws Exception {
    ReplicationRemoteConfigBuilder builder = newReplicationRemoteConfigBuilder();
    Config actual = builder.build(repoName);

    assertThat(actual.getString("remote", owner, "username")).isEqualTo(GitHubApp.GIT_USERNAME);
    assertThat(actual.getString("remote", owner, "password")).isEqualTo(token);
    assertThat(actual.getString("remote", owner, "url")).isEqualTo(gitHubUrl + "/${name}.git");
    assertThat(actual.getStringList("remote", owner, "projects"))
        .isEqualTo(new String[] {repoName});
    assertThat(actual.getStringList("remote", owner, "push"))
        .asList()
        .containsExactly("refs/heads/*:refs/heads/*", "refs/tags/*:refs/tags/*")
        .inOrder();
  }

  @Test
  public void shouldAppendProjectToConfig() throws Exception {
    String prevProject = "test-org/imported-project";
    Config currentConfig = new Config();
    currentConfig.setString("remote", owner, "projects", prevProject);

    ReplicationRemoteConfigBuilder builder = newReplicationRemoteConfigBuilder(currentConfig);
    Config actual = builder.build(repoName);

    assertThat(actual.getString("remote", owner, "username")).isEqualTo(GitHubApp.GIT_USERNAME);
    assertThat(actual.getString("remote", owner, "password")).isEqualTo(token);
    assertThat(actual.getString("remote", owner, "url")).isEqualTo(gitHubUrl + "/${name}.git");
    assertThat(actual.getStringList("remote", owner, "projects"))
        .isEqualTo(new String[] {prevProject, repoName});
    assertThat(actual.getStringList("remote", owner, "push"))
        .asList()
        .containsExactly("refs/heads/*:refs/heads/*", "refs/tags/*:refs/tags/*")
        .inOrder();
  }

  @Test
  public void shouldNotDuplicateProject() throws Exception {
    Config currentConfig = new Config();
    currentConfig.setString("remote", owner, "projects", repoName);

    Config actual = newReplicationRemoteConfigBuilder(currentConfig).build(repoName);

    assertThat(actual.getStringList("remote", owner, "projects"))
        .isEqualTo(new String[] {repoName});
  }

  @Test
  public void shouldNarrowFormerDefaultPushRefSpec() throws Exception {
    Config currentConfig = new Config();
    currentConfig.setString("remote", owner, "push", "refs/*:refs/*");

    Config actual = newReplicationRemoteConfigBuilder(currentConfig).build(repoName);

    assertThat(actual.getStringList("remote", owner, "push"))
        .asList()
        .containsExactly("refs/heads/*:refs/heads/*", "refs/tags/*:refs/tags/*")
        .inOrder();
  }

  @Test
  public void shoudKeepCustomUrlAndPushRefSpecInRemoteConfig() throws Exception {
    Config currentConfig = new Config();
    String customPushRefSpec = "+refs/heads/myheads/*:refs/heads/myheads/*";
    String customUrl = "ssh://github@github.com/myuser/${name}.git";
    currentConfig.setString("remote", owner, "push", customPushRefSpec);
    currentConfig.setString("remote", owner, "url", customUrl);

    ReplicationRemoteConfigBuilder builder = newReplicationRemoteConfigBuilder(currentConfig);
    Config actual = builder.build(repoName);

    assertThat(actual.getString("remote", owner, "push")).isEqualTo(customPushRefSpec);
    assertThat(actual.getString("remote", owner, "url")).isEqualTo(customUrl);
  }

  private ReplicationRemoteConfigBuilder newReplicationRemoteConfigBuilder() throws Exception {
    return newReplicationRemoteConfigBuilder(new Config());
  }

  @SuppressWarnings("unchecked")
  private ReplicationRemoteConfigBuilder newReplicationRemoteConfigBuilder(Config currentConfig)
      throws Exception {
    GitHubApp gitHubAppMock = mock(GitHubApp.class);
    ReplicationRemotesApi replicationRemotesApi = mock(ReplicationRemotesApi.class);
    DynamicItem<ReplicationRemotesApi> replicationRemotesItem = mock(DynamicItem.class);

    when(gitHubAppMock.getInstallationToken(eq(repoName), any())).thenReturn(token);
    when(replicationRemotesApi.get(owner)).thenReturn(currentConfig);
    when(replicationRemotesItem.get()).thenReturn(replicationRemotesApi);

    return new ReplicationRemoteConfigBuilder(replicationRemotesItem, gitHubAppMock, gitHubUrl);
  }
}
