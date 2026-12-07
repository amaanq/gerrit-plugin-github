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

import com.google.common.base.CharMatcher;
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
 * the project.config of the project, following the usual inheritance rules of Gerrit.
 *
 * @param repository the GitHub repository that patch sets are pushed to for workflows to run on,
 *     as owner/name.
 * @param check the name of the check run whose conclusion is voted on the label.
 * @param label the label that the conclusion of the check run is voted on.
 * @param trustedGroup the group whose members have their patch sets pushed automatically on
 *     upload, and whose trigger votes push untrusted patch sets. If unset, nothing is pushed.
 * @param triggerLabel the label a trusted member votes on to push an untrusted patch set.
 * @param triggerVote the minimum vote on {@code triggerLabel} required to push a patch set.
 * @param protectedPaths files and directories (such as workflow definitions) that cannot be pushed
 *     to CI unless both the uploader and change owner are trusted, or the patch set holds the
 *     protected vote.
 * @param protectedLabel optional label maintainers vote on after reviewing protected path changes
 *     to allow CI to run. If unset, maintainers vote manually.
 * @param protectedVote minimum vote on {@code protectedLabel} required to push a protected patch
 *     set.
 */
public record CiConfig(
    String repository,
    String check,
    String label,
    Optional<GroupReference> trustedGroup,
    String triggerLabel,
    int triggerVote,
    List<String> protectedPaths,
    Optional<String> protectedLabel,
    int protectedVote) {
  private static final String DEFAULT_LABEL = "Verified";
  private static final String DEFAULT_TRIGGER_LABEL = "Code-Review";
  private static final List<String> DEFAULT_PROTECTED_PATHS = List.of(".github");

  /** Returns the first path matching any configured protected path or directory. */
  public Optional<String> protectedPathOf(Collection<String> paths) {
    List<String> prefixes =
        protectedPaths.stream()
            .map(CharMatcher.is('/')::trimFrom)
            .filter(p -> !p.isEmpty())
            .toList();
    return paths.stream()
        .sorted()
        .filter(path -> prefixes.stream().anyMatch(p -> path.equals(p) || path.startsWith(p + "/")))
        .findFirst();
  }

  /**
   * Returns the vote string maintainers should apply for a protected patch set (either the
   * protected vote or a manual CI label vote).
   */
  public String protectedApproval() {
    return protectedLabel.map(l -> l + "+" + protectedVote).orElse(label + "+1");
  }

  /** Loads CI settings for a project. */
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
        // FIXME: How to handle this better?  Perhaps invalid configs should cause the bot to
        //        comment that the config is invalid whenever a patch set would otherwise be
        //        verified by the bot.
        LOG.warn(
            "ciTrustedGroup of {} doesn't seem to be a valid group.  This project won't be able to"
                + " push patch sets to GitHub for verification.  Please check that the group exists"
                + " and is spelled correctly.",
            project);
      }
      return Optional.of(
          new CiConfig(
              repository,
              check,
              config.getString("ciLabel", DEFAULT_LABEL),
              trustedGroup,
              config.getString("ciTriggerLabel", DEFAULT_TRIGGER_LABEL),
              config.getInt("ciTriggerVote", 1),
              protectedPaths(config),
              Optional.ofNullable(Strings.emptyToNull(config.getString("ciProtectedLabel"))),
              config.getInt("ciProtectedVote", 1)));
    }

    private static List<String> protectedPaths(PluginConfig config) {
      String[] paths = config.getStringList("ciProtectedPaths");
      return paths.length == 0 ? DEFAULT_PROTECTED_PATHS : List.of(paths);
    }
  }
}
