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
package com.googlesource.gerrit.plugins.github.git;

import com.google.inject.Inject;
import com.google.inject.assistedinject.Assisted;
import com.googlesource.gerrit.plugins.github.GitHubURL;
import com.googlesource.gerrit.plugins.github.app.GitHubApp;
import java.io.IOException;
import java.util.Map;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.kohsuke.github.GHBranch;
import org.kohsuke.github.GHRef;
import org.kohsuke.github.GHRepository;

public class GitHubRepository {
  public interface Factory {
    GitHubRepository create(
        @Assisted("organisation") String organisation, @Assisted("repository") String repository);
  }

  private final GitHubApp gitHubApp;
  private final String organisation;
  private final String repository;
  private final String cloneUrl;

  private final GHRepository ghRepository;

  public String getCloneUrl() {
    return cloneUrl;
  }

  public String getOrganisation() {
    return organisation;
  }

  public String getRepository() {
    return repository;
  }

  @Inject
  public GitHubRepository(
      GitHubApp gitHubApp,
      @GitHubURL String gitHubUrl,
      @Assisted("organisation") String organisation,
      @Assisted("repository") String repository)
      throws IOException {
    this.gitHubApp = gitHubApp;
    this.cloneUrl = gitHubUrl + "/" + organisation + "/" + repository + ".git";
    this.organisation = organisation;
    this.repository = repository;
    this.ghRepository = gitHubApp.getRepository(organisation + "/" + repository);
  }

  public boolean isPrivate() {
    return ghRepository.isPrivate();
  }

  public String getDefaultBranch() {
    return ghRepository.getDefaultBranch();
  }

  public int getSize() {
    return ghRepository.getSize();
  }

  public GHRef[] getRefs() throws IOException {
    return ghRepository.getRefs();
  }

  public Map<String, GHBranch> getBranches() throws IOException {
    return ghRepository.getBranches();
  }

  /** Returns credentials to fetch from the repository, as the GitHub App. */
  public CredentialsProvider getCredentialsProvider() throws IOException {
    return gitHubApp.getCredentialsProvider(organisation + "/" + repository);
  }
}
