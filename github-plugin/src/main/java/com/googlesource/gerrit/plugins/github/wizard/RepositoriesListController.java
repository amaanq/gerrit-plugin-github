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
package com.googlesource.gerrit.plugins.github.wizard;

import com.google.common.base.Strings;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.restapi.AuthException;
import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.permissions.GlobalPermission;
import com.google.gerrit.server.permissions.PermissionBackend;
import com.google.gerrit.server.permissions.PermissionBackendException;
import com.google.gerrit.server.project.ProjectCache;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.GitHubConfig;
import com.googlesource.gerrit.plugins.github.app.GitHubApp;
import com.googlesource.gerrit.plugins.github.oauth.GitHubLogin;
import java.io.IOException;
import java.util.Iterator;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.kohsuke.github.GHPermissionType;
import org.kohsuke.github.GHRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Singleton
public class RepositoriesListController implements VelocityController {
  private static final Logger log = LoggerFactory.getLogger(RepositoriesListController.class);
  private final ProjectCache projects;
  private final GitHubConfig config;
  private final GitHubApp gitHubApp;
  private final PermissionBackend permissionBackend;

  @Inject
  public RepositoriesListController(
      final ProjectCache projects,
      final GitHubConfig config,
      GitHubApp gitHubApp,
      PermissionBackend permissionBackend) {
    this.projects = projects;
    this.config = config;
    this.gitHubApp = gitHubApp;
    this.permissionBackend = permissionBackend;
  }

  @Override
  public void doAction(
      IdentifiedUser user,
      GitHubLogin hubLogin,
      HttpServletRequest req,
      HttpServletResponse resp,
      ControllerErrors errors)
      throws ServletException, IOException {
    // Only users who may create projects can import repositories.
    try {
      permissionBackend.user(user).check(GlobalPermission.CREATE_PROJECT);
    } catch (AuthException e) {
      resp.sendError(HttpServletResponse.SC_FORBIDDEN, "Not permitted to create projects");
      return;
    } catch (PermissionBackendException e) {
      throw new ServletException(e);
    }

    String organisation = req.getParameter("organisation");

    JsonArray jsonRepos = new JsonArray();
    int numRepos = 0;
    String login = hubLogin.getMyself().getLogin();
    Iterator<GHRepository> repoIter =
        gitHubApp
            .listRepositories(
                organisation, organisation.equals(login), config.repositoryListPageSize)
            .iterator();

    while (repoIter.hasNext() && numRepos < config.repositoryListLimit) {
      GHRepository ghRepository = repoIter.next();
      String projectName = ghRepository.getFullName();
      if (projects.get(Project.NameKey.parse(projectName)).isPresent()) {
        continue;
      }
      if (canPush(ghRepository.getPermission(login))) {
        JsonObject repository = new JsonObject();
        repository.add("name", new JsonPrimitive(ghRepository.getName()));
        repository.add("organisation", new JsonPrimitive(organisation));
        repository.add(
            "description", new JsonPrimitive(Strings.nullToEmpty(ghRepository.getDescription())));
        repository.add("private", new JsonPrimitive(Boolean.valueOf(ghRepository.isPrivate())));
        jsonRepos.add(repository);
        numRepos++;
      } else {
        log.warn(
            "Skipping repository {} because user {} has no push/pull access to it",
            ghRepository.getName(),
            user.getUserName());
      }
    }

    resp.getWriter().println(jsonRepos.toString());
  }

  private static boolean canPush(GHPermissionType permission) {
    return permission == GHPermissionType.ADMIN || permission == GHPermissionType.WRITE;
  }
}
