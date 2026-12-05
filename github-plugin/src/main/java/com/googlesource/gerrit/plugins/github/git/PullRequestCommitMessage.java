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

package com.googlesource.gerrit.plugins.github.git;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.common.base.Splitter;
import com.google.common.base.Strings;
import com.google.gerrit.common.FooterConstants;
import com.google.gerrit.common.Nullable;
import com.google.gerrit.entities.Change;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.eclipse.jgit.lib.PersonIdent;
import org.eclipse.jgit.revwalk.FooterKey;
import org.eclipse.jgit.revwalk.FooterLine;

/**
 * Formats the message of the squashed commit of a pull request.
 *
 * <p>The message is made of the title and the description of the pull request, followed by the
 * messages of the commits of the pull request, like the message of a squash merge on GitHub. The
 * Signed-off-by and Co-authored-by trailers of the commits are gathered in the footer, along with
 * Co-authored-by trailers for the commit authors other than the author of the pull request, and the
 * Change-Id trailers of the commits are dropped in favour of the Change-Id of the pull request.
 */
final class PullRequestCommitMessage {
  /** The footer linking the squashed commit to its pull request. */
  static final String PULL_REQUEST_FOOTER = "GitHub-Pull-Request";

  /** A commit of a pull request. */
  record Commit(PersonIdent author, String message) {}

  private static final FooterKey CO_AUTHORED_BY = new FooterKey("Co-authored-by");
  private static final FooterKey SIGNED_OFF_BY = new FooterKey("Signed-off-by");
  private static final Pattern HTML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);

  /** The line that "gh stack" adds to the description of the pull requests it creates. */
  private static final Pattern GH_STACK_FOOTER =
      Pattern.compile("^<sub>.*https://github\\.com/github/gh-stack.*</sub>$", Pattern.MULTILINE);

  private PullRequestCommitMessage() {}

  /**
   * @param author the author of the squashed commit, who does not need to be credited as a
   *     co-author.
   * @param commits the commits of the pull request, oldest first.
   */
  static String format(
      String title,
      @Nullable String description,
      PersonIdent author,
      List<Commit> commits,
      String url,
      Change.Key changeKey) {
    StringBuilder message = new StringBuilder(title.strip()).append("\n\n");
    String body = cleanUpDescription(Strings.nullToEmpty(description));
    if (!body.isEmpty()) {
      message.append(body).append("\n\n");
    }

    Map<String, String> trailers = new LinkedHashMap<>();
    List<String> commitMessages = new ArrayList<>();
    for (Commit commit : commits) {
      if (!isSameIdentity(author, commit.author())) {
        addTrailer(
            trailers,
            CO_AUTHORED_BY.getName()
                + ": "
                + commit.author().getName()
                + " <"
                + commit.author().getEmailAddress()
                + ">");
      }
      commitMessages.add(liftTrailers(normalize(commit.message()), author, trailers));
    }
    if (!isOnlyMessage(commitMessages, title.strip(), body)) {
      for (String commitMessage : commitMessages) {
        message.append(asListItem(commitMessage)).append("\n\n");
      }
    }

    for (String trailer : trailers.values()) {
      message.append(trailer).append("\n");
    }
    return message
        .append(PULL_REQUEST_FOOTER)
        .append(": ")
        .append(url)
        .append("\n")
        .append(FooterConstants.CHANGE_ID.getName())
        .append(": ")
        .append(changeKey)
        .append("\n")
        .toString();
  }

  /**
   * Removes the trailers of a commit message that are either gathered in the footer, or replaced by
   * the trailers of the squashed commit.
   *
   * @return the commit message without these trailers.
   */
  private static String liftTrailers(
      String commitMessage, PersonIdent author, Map<String, String> trailers) {
    // The offsets of footers are in the bytes of the message.
    byte[] message = commitMessage.getBytes(UTF_8);
    List<FooterLine> lifted = new ArrayList<>();
    for (FooterLine footer : FooterLine.fromMessage(message)) {
      if (footer.matches(CO_AUTHORED_BY) && isSameIdentity(author, footer)) {
        lifted.add(footer);
      } else if (footer.matches(CO_AUTHORED_BY) || footer.matches(SIGNED_OFF_BY)) {
        addTrailer(trailers, footer.getKey() + ": " + footer.getValue());
        lifted.add(footer);
      } else if (footer.matches(FooterConstants.CHANGE_ID)) {
        lifted.add(footer);
      }
    }
    if (lifted.isEmpty()) {
      return commitMessage;
    }

    ByteArrayOutputStream kept = new ByteArrayOutputStream(message.length);
    int start = 0;
    for (FooterLine footer : lifted) {
      kept.write(message, start, footer.getStartOffset() - start);
      // Footers end before the end of their line.
      start = Math.min(message.length, footer.getEndOffset() + 1);
    }
    kept.write(message, start, message.length - start);
    return new String(kept.toByteArray(), UTF_8).strip();
  }

  private static void addTrailer(Map<String, String> trailers, String trailer) {
    trailers.putIfAbsent(trailer.toLowerCase(Locale.ROOT), trailer);
  }

  private static boolean isSameIdentity(PersonIdent author, PersonIdent other) {
    return author.getEmailAddress().equalsIgnoreCase(other.getEmailAddress())
        || author.getName().equals(other.getName());
  }

  private static boolean isSameIdentity(PersonIdent author, FooterLine coAuthoredBy) {
    return author.getEmailAddress().equalsIgnoreCase(coAuthoredBy.getEmailAddress());
  }

  /**
   * Whether the only commit of a pull request has the same message as the pull request, as is the
   * case when GitHub fills in the pull request from its only commit.
   */
  private static boolean isOnlyMessage(List<String> commitMessages, String title, String body) {
    return commitMessages.size() == 1
        && commitMessages.get(0).equals(body.isEmpty() ? title : title + "\n\n" + body);
  }

  private static String asListItem(String commitMessage) {
    StringBuilder item = new StringBuilder("* ");
    List<String> lines = Splitter.on('\n').splitToList(commitMessage);
    item.append(lines.get(0));
    for (String line : lines.subList(1, lines.size())) {
      item.append("\n");
      if (!line.isBlank()) {
        item.append("  ").append(line);
      }
    }
    return item.toString();
  }

  /**
   * Removes what does not belong in a commit message from the description of a pull request: the
   * comments left by pull request templates, which are not shown on GitHub, and the advertisement
   * added by "gh stack".
   */
  private static String cleanUpDescription(String description) {
    String cleanDescription = HTML_COMMENT.matcher(normalize(description)).replaceAll("");
    cleanDescription = GH_STACK_FOOTER.matcher(cleanDescription).replaceAll("");
    return normalize(cleanDescription).replaceAll("\n{3,}", "\n\n");
  }

  private static String normalize(String text) {
    return text.replace("\r\n", "\n").strip();
  }
}
