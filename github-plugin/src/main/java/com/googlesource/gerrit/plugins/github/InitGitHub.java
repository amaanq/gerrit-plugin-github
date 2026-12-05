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

import static com.googlesource.gerrit.plugins.github.oauth.GitHubOAuthConfig.CONF_KEY_SECTION;
import static com.googlesource.gerrit.plugins.github.oauth.GitHubOAuthConfig.KeyConfig.CIPHER_ALGORITHM_DEFAULT;
import static com.googlesource.gerrit.plugins.github.oauth.GitHubOAuthConfig.KeyConfig.CIPHER_ALGO_CONFIG_LABEL;
import static com.googlesource.gerrit.plugins.github.oauth.GitHubOAuthConfig.KeyConfig.CURRENT_CONFIG_LABEL;
import static com.googlesource.gerrit.plugins.github.oauth.GitHubOAuthConfig.KeyConfig.IS_CURRENT_DEFAULT;
import static com.googlesource.gerrit.plugins.github.oauth.GitHubOAuthConfig.KeyConfig.KEY_ID_DEFAULT;
import static com.googlesource.gerrit.plugins.github.oauth.GitHubOAuthConfig.KeyConfig.PASSWORD_DEVICE_CONFIG_LABEL;
import static com.googlesource.gerrit.plugins.github.oauth.GitHubOAuthConfig.KeyConfig.PASSWORD_LENGTH_CONFIG_LABEL;
import static com.googlesource.gerrit.plugins.github.oauth.GitHubOAuthConfig.KeyConfig.PASSWORD_LENGTH_DEFAULT;
import static com.googlesource.gerrit.plugins.github.oauth.GitHubOAuthConfig.KeyConfig.SECRET_KEY_ALGORITHM_DEFAULT;
import static com.googlesource.gerrit.plugins.github.oauth.GitHubOAuthConfig.KeyConfig.SECRET_KEY_CONFIG_LABEL;
import static com.googlesource.gerrit.plugins.github.oauth.PasswordGenerator.DEFAULT_PASSWORD_FILE;

import com.google.common.base.Strings;
import com.google.gerrit.extensions.annotations.PluginName;
import com.google.gerrit.extensions.client.AuthType;
import com.google.gerrit.pgm.init.api.ConsoleUI;
import com.google.gerrit.pgm.init.api.InitFlags;
import com.google.gerrit.pgm.init.api.InitStep;
import com.google.gerrit.pgm.init.api.InitUtil;
import com.google.gerrit.pgm.init.api.Section;
import com.google.gerrit.server.config.SitePaths;
import com.google.inject.Inject;
import com.googlesource.gerrit.plugins.github.oauth.PasswordGenerator;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Optional;
import org.eclipse.jgit.errors.ConfigInvalidException;
import org.eclipse.jgit.storage.file.FileBasedConfig;
import org.eclipse.jgit.util.FS;

public class InitGitHub implements InitStep {
  private static final String GITHUB_URL = "https://github.com";
  private static final String GITHUB_API_URL = "https://api.github.com";
  private static final String GITHUB_REGISTER_APP_PATH = "/settings/apps/new";
  private static final String GERRIT_OAUTH_CALLBACK_PATH = "oauth";
  private static final String APP_PRIVATE_KEY_FILE = "app.pem";

  private final String pluginName;
  private final Path sitePath;
  private final Path replicationConfig;
  private final Path pluginData;
  private final ConsoleUI ui;
  private final Section auth;
  private final Section httpd;
  private final Section github;
  private final Section gerrit;
  private final Section.Factory sections;
  private final FileBasedConfig cfg;

  @Inject
  InitGitHub(
      @PluginName String pluginName,
      SitePaths site,
      final ConsoleUI ui,
      final Section.Factory sections,
      InitFlags flags) {
    this.pluginName = pluginName;
    this.sitePath = site.site_path;
    this.replicationConfig = site.etc_dir.resolve("replication.config");
    this.pluginData = site.data_dir.resolve(pluginName);
    this.ui = ui;
    this.sections = sections;
    this.cfg = flags.cfg;
    this.github = sections.get("github", null);
    this.httpd = sections.get("httpd", null);
    this.auth = sections.get("auth", null);
    this.gerrit = sections.get("gerrit", null);
  }

  @Override
  public void run() throws Exception {
    ui.header("GitHub Integration");

    github.string("GitHub URL", "url", GITHUB_URL);
    github.string("GitHub API URL", "apiUrl", GITHUB_API_URL);
    ui.message(
        "\nNOTE: You might need to configure a proxy using http.proxy"
            + " if you run Gerrit behind a firewall.\n");

    String gerritUrl = getAssumedCanonicalWebUrl();
    Path defaultPrivateKey = pluginData.resolve(APP_PRIVATE_KEY_FILE);
    ui.header("GitHub App registration and credentials");
    ui.message(
        "Register two GitHub Apps on:\n%s%s\n"
            + "or on the settings of the organization that is to own them:\n"
            + "the App that Gerrit acts as on GitHub, and the App that users sign in with, which"
            + " can only read their email addresses, so that users do not authorize Gerrit to act"
            + " on their behalf.\n\n",
        github.get("url"), GITHUB_REGISTER_APP_PATH);
    ui.message("Settings of the App that Gerrit acts as (assumed Gerrit URL: %s)\n", gerritUrl);
    ui.message("* GitHub App name: Gerrit Code Review\n");
    ui.message("* Homepage URL: %s\n", gerritUrl);
    ui.message("* Webhook URL: %splugins/%s/webhook\n", gerritUrl, pluginName);
    ui.message("* Webhook secret: a random secret, to be entered below\n");
    ui.message(
        "* Repository permissions: Contents, Pull requests and Workflows (Read and write),"
            + " and Issues (Read-only)\n");
    ui.message("* Organization permissions: Members (Read-only)\n");
    ui.message(
        "* Subscribe to events: Pull request, Issue comment, Pull request review, Pull request"
            + " review comment and Pull request review thread\n\n");
    ui.message(
        "Then generate a private key for the App, copy it to %s, readable only by Gerrit, and"
            + " install the App on the repositories to import.\n\n",
        defaultPrivateKey);

    github.string("GitHub App ID", "appId", null);
    github.passwordForKey("GitHub App Webhook Secret", "webhookSecret");
    String privateKey =
        github.string(
            "GitHub App private key file",
            "appPrivateKey",
            sitePath.relativize(defaultPrivateKey).toString());
    if (!sitePath.resolve(privateKey).toFile().isFile()) {
      ui.message("NOTE: Copy the private key of the App to %s\n", sitePath.resolve(privateKey));
    }

    ui.message("\nSettings of the App that users sign in with\n");
    ui.message("* GitHub App name: Gerrit Code Review sign-in\n");
    ui.message("* Homepage URL: %s\n", gerritUrl);
    ui.message("* Callback URL: %s%s\n", gerritUrl, GERRIT_OAUTH_CALLBACK_PATH);
    ui.message("* Expire user authorization tokens: checked\n");
    ui.message("* Webhook: inactive\n");
    ui.message("* Account permissions: Email addresses (Read-only), and no other permissions\n\n");
    ui.message("Then generate a client secret for the App, which needs no installation.\n\n");

    github.string("Sign-in GitHub App Client ID", "clientId", null);
    github.passwordForKey("Sign-in GitHub App Client Secret", "clientSecret");
    github.string("Gerrit account of the GitHub App", "appAccount", "github-app");

    AuthType authType =
        auth.select(
            "Gerrit OAuth implementation",
            "type",
            AuthType.HTTP,
            EnumSet.of(AuthType.HTTP, AuthType.OAUTH));
    if (authType.equals(AuthType.HTTP)) {
      auth.string("HTTP Authentication Header", "httpHeader", "GITHUB_USER");
      httpd.set("filterClass", "com.googlesource.gerrit.plugins.github.oauth.OAuthFilter");
      authSetDefault("httpExternalIdHeader", "GITHUB_OAUTH_TOKEN");
      authSetDefault("loginUrl", "/login");
      authSetDefault("loginText", "Sign-in with GitHub");
      authSetDefault("registerPageUrl", "/#/register");
    } else {
      httpd.unset("filterClass");
      httpd.unset("httpHeader");
    }

    setupGitHubOAuthTokenCipher();
    setupReplicationAutoReload();
  }

  /**
   * Makes the replication plugin reload its configuration when it changes, so that it uses the
   * replication remotes that the plugin sets up for imported repositories right away.
   */
  private void setupReplicationAutoReload() throws IOException, ConfigInvalidException {
    FileBasedConfig replication = new FileBasedConfig(replicationConfig.toFile(), FS.DETECTED);
    replication.load();
    if (replication.getString("gerrit", null, "autoReload") != null) {
      return;
    }
    replication.setBoolean("gerrit", null, "autoReload", true);
    replication.save();
    ui.message(
        "Enabled gerrit.autoReload in %s, so that the replication plugin uses the replication"
            + " remotes of imported repositories right away\n",
        replicationConfig);
  }

  private void setupGitHubOAuthTokenCipher() {
    ui.header("GitHub OAuth token cipher configuration");
    Optional<String> maybeCurrentKeyId = getCurrentKeyId();

    boolean configureNewPasswordDevice = false;
    if (maybeCurrentKeyId.isPresent()) {
      if (!ui.yesno(
          false,
          "Current GitHub OAuth token cipher is configured under the %s key id. Do you want to"
              + " configure a new one?",
          maybeCurrentKeyId.get())) {
        return;
      }

      String notUniqueKeyIdPrefix = "K";
      do {
        String newKeyId = ui.readString("some-key-id", "%sey identifier", notUniqueKeyIdPrefix);
        if (cfg.getSubsections(CONF_KEY_SECTION).contains(newKeyId)) {
          notUniqueKeyIdPrefix =
              String.format(
                  "Provided key id '%s' already exists. Please provide a different key.", newKeyId);
          continue;
        }

        cfg.setBoolean(CONF_KEY_SECTION, maybeCurrentKeyId.get(), CURRENT_CONFIG_LABEL, false);
        maybeCurrentKeyId = Optional.of(newKeyId);
        configureNewPasswordDevice = true;
        break;
      } while (true);
    }

    String currentKeyId = maybeCurrentKeyId.orElse(KEY_ID_DEFAULT);
    ui.message("Configuring GitHub OAuth token cipher under '%s' key id\n", currentKeyId);
    Section gitHubKey = sections.get(CONF_KEY_SECTION, currentKeyId);

    gitHubKey.set(CURRENT_CONFIG_LABEL, "true");

    Path defaultPasswordPath = pluginData.resolve(DEFAULT_PASSWORD_FILE);
    String currentPasswordPath =
        gitHubKey.string(
            "Password file or device",
            PASSWORD_DEVICE_CONFIG_LABEL,
            configureNewPasswordDevice ? null : defaultPasswordPath.toString());
    if (defaultPasswordPath.toString().equalsIgnoreCase(currentPasswordPath)) {
      pluginData.toFile().mkdirs();
      if (new PasswordGenerator().generate(Path.of(currentPasswordPath))) {
        ui.message(
            "New password (%d bytes long) was generated under '%s' file.\n",
            PASSWORD_LENGTH_DEFAULT, currentPasswordPath);
      } else {
        ui.message(
            "The file under '%s' path already exists. Password wasn't regenerated.\n",
            currentPasswordPath);
      }
    } else {
      // ask for length only if default password is not used
      gitHubKey.set(
          PASSWORD_LENGTH_CONFIG_LABEL,
          String.valueOf(ui.readInt(PASSWORD_LENGTH_DEFAULT, "Password length in bytes")));
    }

    gitHubKey.string(
        "The algorithm to be used to encrypt the provided password",
        SECRET_KEY_CONFIG_LABEL,
        SECRET_KEY_ALGORITHM_DEFAULT);

    gitHubKey.string(
        "The algorithm to be used for encryption/decryption",
        CIPHER_ALGO_CONFIG_LABEL,
        CIPHER_ALGORITHM_DEFAULT);
  }

  private Optional<String> getCurrentKeyId() {
    return cfg.getSubsections(CONF_KEY_SECTION).stream()
        .filter(
            keyId ->
                cfg.getBoolean(CONF_KEY_SECTION, keyId, CURRENT_CONFIG_LABEL, IS_CURRENT_DEFAULT))
        .findFirst();
  }

  private void authSetDefault(String key, String defValue) {
    if (Strings.isNullOrEmpty(auth.get(key))) {
      auth.set(key, defValue);
    }
  }

  /** Returns the URL that Gerrit is assumed to be reached at, ending with a slash. */
  private String getAssumedCanonicalWebUrl() {
    String url = gerrit.get("canonicalWebUrl");
    if (url != null) {
      return url.endsWith("/") ? url : url + "/";
    }

    String httpListen = httpd.get("listenUrl");
    if (httpListen != null) {
      try {
        return InitUtil.toURI(httpListen).toString();
      } catch (URISyntaxException e) {
      }
    }

    return String.format("http://%s:8080/", InitUtil.hostname());
  }

  @Override
  public void postRun() throws Exception {}
}
