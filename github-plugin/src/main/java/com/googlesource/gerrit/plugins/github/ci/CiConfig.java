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

package com.googlesource.gerrit.plugins.github.ci;

import com.google.common.base.Strings;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.annotations.PluginName;
import com.google.gerrit.server.config.PluginConfig;
import com.google.gerrit.server.config.PluginConfigFactory;
import com.google.gerrit.server.project.NoSuchProjectException;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.Optional;

/**
 * The settings of a project for running GitHub Actions on its changes, from the plugin's section of
 * the project.config of the project, following the usual inheritance rules of Gerrit.
 *
 * @param repository the GitHub repository that patch sets are pushed to for workflows to run on,
 *     as owner/name.
 * @param check the name of the check run whose conclusion is voted on the label.
 * @param label the label that the conclusion of the check run is voted on.
 */
public record CiConfig(String repository, String check, String label) {
  private static final String DEFAULT_LABEL = "Verified";

  /** Loads CI settings for a project. */
  @Singleton
  public static class Loader {
    private final PluginConfigFactory configFactory;
    private final String pluginName;

    @Inject
    Loader(PluginConfigFactory configFactory, @PluginName String pluginName) {
      this.configFactory = configFactory;
      this.pluginName = pluginName;
    }

    /** Returns the settings of a project, or none if it does not run GitHub Actions. */
    public Optional<CiConfig> of(Project.NameKey project) {
      PluginConfig config;
      try {
        config = configFactory.getFromProjectConfigWithInheritance(project, pluginName);
      } catch (NoSuchProjectException e) {
        return Optional.empty();
      }
      String repository = config.getString("ciRepository");
      String check = config.getString("ciCheck");
      if (Strings.isNullOrEmpty(repository) || Strings.isNullOrEmpty(check)) {
        return Optional.empty();
      }
      return Optional.of(
          new CiConfig(repository, check, config.getString("ciLabel", DEFAULT_LABEL)));
    }
  }
}
