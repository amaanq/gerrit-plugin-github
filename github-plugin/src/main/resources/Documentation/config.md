
GitHub configuration during Gerrit init
---------------------------------------

This plugin provides a customized Gerrit init step for the self-configuration of
the main GitHub and Gerrit authentication settings for allowing the github-oauth
library to work properly.

Users log in through the GitHub App, with the GitHub OAuth library, which relies on Gerrit HTTP authentication defined during the standard
Gerrit init steps. It also requires GitHub OAuth token cipher configuration
(details `Key configuration` section) but provides convenient defaults for it.
See below a sample session of relevant init steps for a default
configuration pointing to the Web GitHub instance:

```
   *** GitHub Integration
   *** 

   GitHub URL                     [https://github.com]: 
   GitHub API URL                 [https://api.github.com]: 

   NOTE: You might need to configure a proxy using http.proxy if you run Gerrit behind a firewall.

   *** GitHub App registration and credentials
   *** 

   Register two GitHub Apps on:
   https://github.com/settings/apps/new
   or on the settings of the organization that is to own them:
   the App that Gerrit acts as on GitHub, and the App that users sign in with, which can only read their email addresses, so that users do not authorize Gerrit to act on their behalf.

   Settings of the App that Gerrit acts as (assumed Gerrit URL: http://localhost:8080/)
   * GitHub App name: Gerrit Code Review
   * Homepage URL: http://localhost:8080/
   * Webhook URL: http://localhost:8080/plugins/github-plugin/webhook
   * Webhook secret: a random secret, to be entered below
   * Repository permissions: Contents, Pull requests and Workflows (Read and write)
   * Organization permissions: Members (Read-only)
   * Subscribe to events: Pull request

   Then generate a private key for the App, copy it to gerrit/data/github-plugin/app.pem, readable only by Gerrit, and install the App on the repositories to import.

   GitHub App ID                  []: 123456
   GitHub App Webhook Secret      : 
                confirm password : 
   GitHub App private key file    [data/github-plugin/app.pem]: 

   Settings of the App that users sign in with
   * GitHub App name: Gerrit Code Review sign-in
   * Homepage URL: http://localhost:8080/
   * Callback URL: http://localhost:8080/oauth
   * Expire user authorization tokens: checked
   * Webhook: inactive
   * Account permissions: Email addresses (Read-only), and no other permissions

   Then generate a client secret for the App, which needs no installation.

   Sign-in GitHub App Client ID   []: Iv23liAbCdEfGhIjKlMn
   Sign-in GitHub App Client Secret : 
                confirm password : 
   Gerrit account of the GitHub App [github-app]: 
   Gerrit OAuth implementation    [http/?]: 
   HTTP Authentication Header     [GITHUB_USER]: 

   *** GitHub OAuth token cipher configuration
   ***

   Configuring GitHub OAuth token cipher under 'current' key id
   Password file or device        [gerrit/data/github-plugin/default.key]:
   New password (16 bytes long) was generated under 'gerrit/data/github-plugin/default.key' file.
   The algorithm to be used to encrypt the provided password [AES]:
   The algorithm to be used for encryption/decryption [AES/ECB/PKCS5Padding]:
```

Configuration
-------------

GitHub plugin read his configuration from gerrit.config under the `[github]` section.

github.url
:   GitHub homepage URL. Default is `https://github.com`. Can be customized to a different 
    value for GitHub:Enterprise integration

**NOTE** You might need to configure a proxy using the configuration `http.proxy` if you run
Gerrit behind a firewall.

github.apiUrl
:   GitHub API URL. Default is `https://api.github.com`. Can be customized to a different 
    value for GitHub:Enterprise integration

github.clientId
:   The `Client ID` of the GitHub App that users sign in with, shown in the settings of the App
    on GitHub. That App is not the one that Gerrit acts as, and should only read the email
    addresses of users, as signing in through an App authorizes all of its permissions for the
    user. Required.

github.clientSecret
:   A `Client Secret` of the GitHub App that users sign in with, generated in the settings of the
    App on GitHub. Required. Set it in `secure.config`.

github.appId
:   The `App ID` of the GitHub App, shown in the settings of the App on GitHub. Required.

github.appPrivateKey
:   Path to the private key of the GitHub App, as downloaded from the settings of the App on
    GitHub, either absolute or relative to the Gerrit site. The plugin authenticates as the App
    with it, and acts on repositories through the installations of the App.
    Default is `data/github-plugin/app.pem`.

github.appAccount
:   User name of the Gerrit account that the GitHub App acts as in Gerrit, for example to import
    pull requests notified by the webhook of the App, and to import repositories. The account is
    created when the plugin starts if it does not exist, as a member of the `Service Users` group.
    Default is `github-app`.

github.webhookSecret
:   The webhook secret of the GitHub App, to verify that webhook events are sent by GitHub.
    Webhook events are rejected if it is not set. Set it in `secure.config`.

github.httpConnectionTimeout
:   Maximum time to wait for GitHub API to answer to a new HTTP connection attempt.
    Values should use common common unit unit suffixes to express their setting:
    * ms, milliseconds
    * s, sec, second, seconds
    * m, min, minute, minutes
    * h, hr, hour, hours
    Default value: 30 seconds

github.httpReadTimeout
:   Maximum time to wait for GitHub API to respond or send data over an existing HTTP connection.
    Values should use common common unit unit suffixes to express their setting:
    * ms, milliseconds
    * s, sec, second, seconds
    * m, min, minute, minutes
    * h, hr, hour, hours
    Default value: 30 seconds

github.wizardFlow
:   Define the transition from one page to another during the initial
    user setup wizard flow. The format of the value is the following:
    `page => next page` or `page R> next page` for redirections.

    The example below shows an initial wizard that guides through
    the import of repositories, pull-requests and then redirects
    to the Gerrit projects admin page.

    **Example:**
    ```
    wizardFlow = account.gh => repositories.html
    wizardFlow = repositories-next.gh => pullrequests.html
    wizardFlow = pullrequests-next.gh R> / #/admin/projects/
    ```

github.<domain>.wizardFlow
:   Allow to customise the GitHub wizard flow for the domain `<domain>`.
    This setting is useful for multi-site setups where the GitHub
    import Wizard can be different between sites.

    The example below shows an initial wizard that guides through
    the import of repositories for all sites, but redirects to
    the Eclipse ECA sign page for the `eclipse.gerrithub.io` site.

    **Example:**
    ```
    [github]
      wizardFlow = account.gh => repositories.html

    [github "eclipse.gerrithub.io"]
      wizardFlow = account.gh R> eclipse-eca.html
    ```

Key Configuration
-------------

Since this plugin obtains credentials from Github and persists them in Gerrit,
it also takes care of encrypting them at rest. Encryption configuration is a
mandatory step performed during the plugin init (that also provides convenient
defaults). The Gerrit admin can introduce its own cipher configuration
(already in init step) by setting the following parameters.

github-key.<key-id>.passwordDevice
: The device or file where to retrieve the encryption passphrase.\
This is a required parameter for `key-id` configuration.

github-key.<key-id>.passwordLength
: The length in bytes of the password read from the passwordDevice.\
Default: 16

github-key.<key-id>.cipherAlgorithm
: The algorithm to be used for encryption/decryption. Available algorithms are
described in
the [Cipher section](https://docs.oracle.com/en/java/javase/11/docs/specs/security/standard-names.html#cipher-algorithm-names)
of the Java Cryptography Architecture Standard Algorithm Name Documentation.\
Default: AES/ECB/PKCS5Padding

github-key.<key-id>.secretKeyAlgorithm
: The algorithm to be used to encrypt the provided password. Available
algorithms are described in
the [Cipher section](https://docs.oracle.com/en/java/javase/11/docs/specs/security/standard-names.html#cipher-algorithm-names)
of the Java Cryptography Architecture Standard Algorithm Name Documentation.\
Default: AES

github-key.<key-id>.current
: Whether this configuration is the current one, and it should be used to
encrypt new Github credentials. Note that _exactly_ one github-key configuration
must be set to `current`, otherwise an error exception will be thrown.\
Default: false

As you can observe, in order to support key rotations, multiple `github-key`
can be specified in configuration. credentials encrypted with a `<key-id>` key
can still be decrypted as long as the `github-key.<key-id>` stanza is available
in the configuration. New credentials will always be encrypted with
the `current` `<key-id>`.

*Notes:*
Unencrypted oauth tokens will be handled gracefully and just passed through to
github by the decryption algorithm. This is done so that oauth tokens that were
persisted _before_ the encryption feature was implemented will still be
considered valid until their natural expiration time.

Plugin will not start if no `github-key.<key-id>` section, marked as current,
exists in configuration. One needs to either configure it manually or call init
for a default configuration to be created.

GitHub Actions
--------------

A project can run GitHub Actions on its changes, in a GitHub repository that
patch sets are pushed to as branches named `review/<change>/<patch set>`. The
workflows of that repository run on pushes to those branches, and the
conclusion of one of their check runs is voted on a label of the patch set,
Verified by default, as the GitHub App. Only the current patch set of an open
change is voted on, and the results of earlier patch sets are posted without a
vote. The branch is deleted once the result is posted, when a newer patch set
is uploaded, and when the change is merged or abandoned. Re-running the check
run on GitHub votes again.

Private and work in progress changes are not pushed, as the repository can be
public. Their current patch set is pushed when they become public or ready for
review.

The App needs Contents and Workflows (Read and write) and Checks (Read-only) on
that repository, and the *Check run* event. Workflows is needed to push patch
sets that change workflows. Its account needs the permission to vote on the
label.

The settings are in the `plugin "github-plugin"` section of the project.config
of the project, or of a parent project.

```
  [plugin "github-plugin"]
    ciRepository = example/project-ci
    ciCheck = Required Checks
    ciTrustedGroup = group CI Trusted
    ciTriggerLabel = Code-Review
    ciTriggerVote = 1
    ciManualPath = .github
```

plugin.github-plugin.ciRepository
: The GitHub repository that patch sets are pushed to, as `owner/name`. It can
be the repository that the project is replicated to, as long as the
replication remote leaves its `mirror` option off, which would delete the
branches of patch sets. Workflows that run on pushes to its branches get the
token and secrets of the repository, unlike those of pull requests from forks,
so keep the workflows that run on patch sets to read access and no secrets.
Required.

plugin.github-plugin.ciCheck
: The name of the check run whose conclusion is voted on. A workflow job that
needs every other job works well for this. Required.

plugin.github-plugin.ciLabel
: The label that the conclusion is voted on: +1 when the run succeeds, -1 when
it fails or times out, and no vote when it is cancelled or skipped.\
Default: Verified

plugin.github-plugin.ciTrustedGroup
: The group whose members' patch sets are pushed as soon as they upload them,
unless the change of someone else changes a manual path. The patch sets that
anyone else uploads are pushed when a member of the group votes the trigger
vote on them, as the workflows run with the runners, caches and secrets of the
repository. Without it, nothing is pushed.

plugin.github-plugin.ciTriggerLabel
: The label that a member of the trusted group votes on to push a patch set
that someone else uploaded.\
Default: Code-Review

plugin.github-plugin.ciTriggerVote
: The lowest vote on the trigger label that pushes a patch set. Raising a vote
that already reached it does not push the patch set again.\
Default: 1

plugin.github-plugin.ciManualPath
: A directory or file that a patch set could rewrite its workflows through. A
patch set that changes it is not pushed at all if someone outside the trusted
group uploaded it or owns its change, as its workflows could do anything that
the token of the repository allows. Other patch sets that change it are pushed,
and their result is posted without a vote, for someone to vote by hand. The
patch set is compared with the branch that it targets, so the changes that it
is based on and the old paths of renamed files count. Can be repeated.\
Default: .github

The Checks tab of each change shows the check runs of its patch sets on
GitHub.
