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

package com.googlesource.gerrit.plugins.github.comments;

import com.google.common.annotations.VisibleForTesting;
import com.google.gerrit.common.Nullable;
import com.google.gerrit.server.config.GerritServerConfig;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.googlesource.gerrit.plugins.github.BotMessages;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.eclipse.jgit.lib.Config;

/**
 * The text that the bodies of comments made on GitHub are imported as on Gerrit.
 *
 * <p>Gerrit rejects comments and messages longer than change.commentSizeLimit, which the comments
 * of bots on GitHub often are. Bodies that are too long are cut short, leaving room for the text
 * they are imported in, such as the mention of their author.
 *
 * <p>Additionaly, GitHub allows a restricted set of HTML tags to be present in Markdown comments
 * but Gerrit doesn't, so this class converts the HTML outside of code blocks into Markdown where
 * possible, and drops anything that's (currently) unsupported.
 *
 * <p>Edits of comments look for the old body as it was imported, so this has to give the same text
 * for the same body.
 */
@Singleton
public class ImportedBodies {
  /** The room left for the text that bodies are imported in. */
  private static final int ROOM = 1 << 10;

  private static final String NOTE = "\n\n" + BotMessages.GITHUB_CUT_SHORT;

  private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.DOTALL;
  private static final Pattern HTML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);

  /** Tags that will never be added to Gerrit comments. */
  private static final Pattern DROPPED_TAGS =
      Pattern.compile("</?(picture|span|sub|sup)\\b[^>]*>|<source\\b[^>]*>", FLAGS);

  /** Images, which aren't allowed in Gerrit's markdown, so we replace them with their alt text. */
  private static final Pattern IMAGE = Pattern.compile("<img\\b[^>]*>", FLAGS);

  private static final Pattern ALT = Pattern.compile("\\balt=\"([^\"]*)\"", FLAGS);

  /** HTML-style links, which are replaced with Markdown-style links. */
  private static final Pattern LINK =
      Pattern.compile("<a\\b[^>]*?\\bhref=\"([^\"]*)\"[^>]*>(.*?)</a>", FLAGS);

  /** Summary blocks, replaced with bold text. */
  // TODO: Create a plugin that enables Gerrit to render summary blocks, as they're
  //       quite useful even on their own.
  private static final Pattern SUMMARY = Pattern.compile("<summary\\b[^>]*>(.*?)</summary>", FLAGS);

  // Various HTML tags that already have Markdown-native equivalents.
  private static final Pattern STRONG = Pattern.compile("<(strong|b)>(.*?)</\\1>", FLAGS);
  private static final Pattern EMPHASIS = Pattern.compile("<(em|i)>(.*?)</\\1>", FLAGS);
  private static final Pattern CODE = Pattern.compile("<code>(.*?)</code>", FLAGS);
  private static final Pattern HEADING = Pattern.compile("<h([1-6])\\b[^>]*>(.*?)</h\\1>", FLAGS);
  private static final Pattern ITEM = Pattern.compile("<li\\b[^>]*>", FLAGS);

  /** Block tags that we replace with newlines so that the structure of the text is preserved. */
  // TODO: Like with the above, some of these are quite useful on their own, so
  //       we should create a plugin that enables Gerrit to render them.
  private static final Pattern BLOCK =
      Pattern.compile(
          "</?(details|dl|dd|dt|div|p|ul|ol|li|blockquote|table|thead|tbody|tr|td|th)\\b[^>]*>"
              + "|<(br|hr)\\s*/?>",
          FLAGS);

  private static final Pattern BLANK_LINES = Pattern.compile("\\n\\s*\\n(\\s*\\n)+");

  private final int maxLength;

  @Inject
  ImportedBodies(@GerritServerConfig Config config) {
    this(config.getInt("change", "commentSizeLimit", 16 << 10));
  }

  @VisibleForTesting
  ImportedBodies(int commentSizeLimit) {
    maxLength =
        commentSizeLimit > 0
            ? Math.max(commentSizeLimit - ROOM, commentSizeLimit / 2)
            : Integer.MAX_VALUE;
  }

  /**
   * Returns the text that the body of a comment is imported as: the body, cut short at the end of a
   * line if it is too long.
   */
  @Nullable
  public String of(@Nullable String body) {
    if (body != null) {
      body = markdownOf(body);
    }
    if (body == null || body.length() <= maxLength) {
      return body;
    }
    int end = Math.max(0, maxLength - NOTE.length());
    int lineEnd = body.lastIndexOf('\n', end);
    if (lineEnd > 0) {
      end = lineEnd;
    } else if (end > 0 && Character.isHighSurrogate(body.charAt(end - 1))) {
      end--;
    }
    return body.substring(0, end).stripTrailing() + NOTE;
  }

  /** Returns a body with its HTML outside of code blocks turned into markdown. */
  @VisibleForTesting
  static String markdownOf(String body) {
    String uncommented = HTML_COMMENT.matcher(body).replaceAll("");

    List<String> out = new ArrayList<>();
    StringBuilder prose = new StringBuilder();
    String fence = null;
    for (String line : uncommented.split("\n", -1)) {
      String trimmed = line.stripLeading();

      if (fence == null && (trimmed.startsWith("```") || trimmed.startsWith("~~~"))) {
        out.add(proseOf(prose.toString()));

        prose.setLength(0);
        fence = trimmed.substring(0, 3);
        out.add(line);
      } else if (fence != null) {
        out.add(line);

        if (trimmed.startsWith(fence)) {
          fence = null;
        }
      } else {
        prose.append(line).append('\n');
      }
    }
    out.add(proseOf(prose.toString()));

    return BLANK_LINES.matcher(String.join("\n", out)).replaceAll("\n\n").strip();
  }

  private static String proseOf(String html) {
    String text = DROPPED_TAGS.matcher(html).replaceAll("");
    text =
        replace(
            IMAGE,
            text,
            m -> {
              Matcher alt = ALT.matcher(m.group());
              return alt.find() ? alt.group(1) : "";
            });
    text =
        replace(
            LINK,
            text,
            m -> {
              String url = m.group(1).replace("&amp;", "&");
              String label = m.group(2).strip();
              return label.isEmpty() ? url : "[" + label + "](" + url + ")";
            });
    text =
        replace(
            SUMMARY,
            text,
            m -> "\n**" + STRONG.matcher(m.group(1)).replaceAll("$2").strip() + "**\n");
    text = replace(STRONG, text, m -> "**" + m.group(2) + "**");
    text = replace(EMPHASIS, text, m -> "*" + m.group(2) + "*");
    text = replace(CODE, text, m -> "`" + m.group(1) + "`");
    text =
        replace(
            HEADING,
            text,
            m -> "\n" + "#".repeat(Integer.parseInt(m.group(1))) + " " + m.group(2).strip() + "\n");
    text = ITEM.matcher(text).replaceAll("\n- ");
    return BLOCK.matcher(text).replaceAll("\n");
  }

  private static String replace(
      Pattern pattern, String text, Function<MatchResult, String> replacement) {
    return pattern.matcher(text).replaceAll(m -> Matcher.quoteReplacement(replacement.apply(m)));
  }
}
