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
package com.googlesource.gerrit.plugins.github;

import com.google.gerrit.extensions.annotations.Listen;
import com.google.gerrit.extensions.annotations.PluginName;
import com.google.gerrit.extensions.client.AuthType;
import com.google.gerrit.extensions.client.MenuItem;
import com.google.gerrit.extensions.webui.TopMenu;
import com.google.gerrit.server.CurrentUser;
import com.google.gerrit.server.IdentifiedUser;
import com.google.gerrit.server.config.AuthConfig;
import com.google.gerrit.server.permissions.GlobalPermission;
import com.google.gerrit.server.permissions.PermissionBackend;
import com.google.gerrit.server.permissions.PermissionBackendException;
import com.google.inject.Inject;
import com.google.inject.Provider;
import com.google.inject.Singleton;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Listen
@Singleton
public class GitHubTopMenu implements TopMenu {
  private static final Logger log = LoggerFactory.getLogger(GitHubTopMenu.class);

  private final MenuItem profile;
  private final MenuItem repositories;
  private final MenuItem pullRequests;
  private final Provider<CurrentUser> userProvider;
  private final PermissionBackend permissionBackend;
  private final AuthConfig authConfig;

  @Inject
  public GitHubTopMenu(
      @PluginName String pluginName,
      Provider<CurrentUser> userProvider,
      PermissionBackend permissionBackend,
      AuthConfig authConfig) {
    String baseUrl = "/plugins/" + pluginName;
    this.profile = getItem("Profile", baseUrl + "/static/account.html");
    this.repositories = getItem("Repositories", baseUrl + "/static/repositories.html");
    this.pullRequests = getItem("Pull Requests", baseUrl + "/static/pullrequests.html");
    this.userProvider = userProvider;
    this.permissionBackend = permissionBackend;
    this.authConfig = authConfig;
  }

  private MenuItem getItem(String anchorName, String urlPath) {
    return new MenuItem(anchorName, urlPath, "");
  }

  @Override
  public List<MenuEntry> getEntries() {
    CurrentUser user = userProvider.get();
    if (!(user instanceof IdentifiedUser)
        ||
        // Only with HTTP authentication we can transparently trigger OAuth if needed
        !authConfig.getAuthType().equals(AuthType.HTTP)) {
      return Collections.emptyList();
    }
    List<MenuItem> items = new ArrayList<>();
    items.add(profile);
    // Importing repositories creates projects.
    if (canCreateProjects(user)) {
      items.add(repositories);
    }
    items.add(pullRequests);
    return List.of(new MenuEntry("GitHub", items));
  }

  private boolean canCreateProjects(CurrentUser user) {
    try {
      return permissionBackend.user(user).test(GlobalPermission.CREATE_PROJECT);
    } catch (PermissionBackendException e) {
      log.warn("Cannot tell whether {} can create projects", user.getLoggableName(), e);
      return false;
    }
  }
}
