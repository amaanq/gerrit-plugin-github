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

package com.googlesource.gerrit.plugins.github.git;

import com.google.common.base.Optional;
import com.google.common.base.Strings;
import java.io.IOException;
import org.eclipse.jgit.lib.PersonIdent;
import org.kohsuke.github.GHUser;

public class GitHubUser {
  public final String login;
  public final String name;
  public final String email;

  private GitHubUser(GHUser gitHubUser, PersonIdent author) throws IOException {
    this.login = gitHubUser.getLogin();
    this.name = initFullName(gitHubUser).or(author.getName());
    this.email = initEmail(gitHubUser).or(author.getEmailAddress());
  }

  private static Optional<String> initEmail(GHUser gitHubUser) throws IOException {
    return Optional.fromNullable(Strings.emptyToNull(gitHubUser.getEmail()));
  }

  private static Optional<String> initFullName(GHUser gitHubUser) throws IOException {
    return Optional.fromNullable(Strings.emptyToNull(gitHubUser.getName()));
  }

  private GitHubUser(String login, String name, String email) {
    this.login = login;
    this.name = name;
    this.email = email;
  }

  /**
   * Returns a GitHub user as known on GitHub alone, whose name and email address are only known if
   * the user made them public.
   */
  public static GitHubUser of(GHUser gitHubUser) throws IOException {
    return new GitHubUser(
        gitHubUser.getLogin(), initFullName(gitHubUser).orNull(), initEmail(gitHubUser).orNull());
  }

  /**
   * Returns the author of a pull request, whose name and email address are taken from the author of
   * its commits if the author did not make them public on GitHub.
   */
  public static GitHubUser from(GHUser gitHubUser, PersonIdent author) throws IOException {
    return new GitHubUser(gitHubUser, author);
  }
}
