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
import com.google.gerrit.entities.GroupReference;
import com.google.gerrit.entities.Project;
import com.google.gerrit.extensions.annotations.PluginName;
import com.google.gerrit.server.config.PluginConfig;
import com.google.gerrit.server.config.PluginConfigFactory;
import com.google.gerrit.server.project.NoSuchProjectException;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The settings of a project for running GitHub Actions on its changes, from the plugin's section of
 * its project.config, inherited from its parents.
 *
 * @param repository the GitHub repository that patch sets are pushed to for their workflows to run,
 *     as owner/name.
 * @param check the name of the check run whose conclusion is voted on the label.
 * @param label the label that the conclusion of the check run is voted on.
 * @param trustedGroup the group whose members' patch sets are pushed as soon as they upload them,
 *     and whose trigger vote pushes the patch sets of anyone else. Without it, nothing is pushed.
 * @param triggerLabel the label that a member of the trusted group votes on to push a patch set.
 * @param triggerVote the lowest vote on the trigger label that pushes a patch set.
 * @param manualPaths the directories and files that make a patch set get no vote when it changes
 *     any of them, and not be pushed at all if someone outside the trusted group uploaded it or
 *     owns its change, as they include the workflows, which a patch set could rewrite to pass or to
 *     run anything with the token of the repository.
 */
public record CiConfig(
    String repository,
    String check,
    String label,
    Optional<GroupReference> trustedGroup,
    String triggerLabel,
    int triggerVote,
    List<String> manualPaths) {
  private static final List<String> DEFAULT_MANUAL_PATHS = List.of(".github");

  /** Returns the first of the paths that is one of the manual paths or under one of them. */
  public Optional<String> manualPathOf(Collection<String> paths) {
    List<String> prefixes =
        manualPaths.stream().map(CiConfig::trimSlashes).filter(p -> !p.isEmpty()).toList();
    return paths.stream()
        .sorted()
        .filter(path -> prefixes.stream().anyMatch(p -> path.equals(p) || path.startsWith(p + "/")))
        .findFirst();
  }

  private static String trimSlashes(String path) {
    int start = 0;
    int end = path.length();
    while (start < end && path.charAt(start) == '/') {
      start++;
    }
    while (end > start && path.charAt(end - 1) == '/') {
      end--;
    }
    return path.substring(start, end);
  }

  /** Reads the settings of projects. */
  @Singleton
  public static class Loader {
    private static final Logger LOG = LoggerFactory.getLogger(Loader.class);

    private final PluginConfigFactory configFactory;
    private final String pluginName;

    @Inject
    Loader(PluginConfigFactory configFactory, @PluginName String pluginName) {
      this.configFactory = configFactory;
      this.pluginName = pluginName;
    }

    private static List<String> manualPaths(PluginConfig config) {
      String[] paths = config.getStringList("ciManualPath");
      return paths.length == 0 ? DEFAULT_MANUAL_PATHS : List.of(paths);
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
      Optional<GroupReference> trustedGroup = config.getGroupReference("ciTrustedGroup");
      if (trustedGroup.isEmpty() && !Strings.isNullOrEmpty(config.getString("ciTrustedGroup"))) {
        LOG.warn(
            "ciTrustedGroup of {} is not a group of its groups file, so nothing is pushed",
            project);
      }
      return Optional.of(
          new CiConfig(
              repository,
              check,
              config.getString("ciLabel", "Verified"),
              trustedGroup,
              config.getString("ciTriggerLabel", "Code-Review"),
              config.getInt("ciTriggerVote", 1),
              manualPaths(config)));
    }
  }
}
