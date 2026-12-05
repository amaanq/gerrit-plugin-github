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

import com.google.common.base.Splitter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The lines of a file that review comments can be on in a pull request, which are the lines of the
 * hunks of its diff, as given by the patch of the file.
 */
class DiffHunks {
  private static final Pattern HUNK_HEADER =
      Pattern.compile("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@");

  /** The lines of a hunk on one side of the diff. */
  private record Hunk(int first, int last) {
    boolean contains(int line) {
      return line >= first && line <= last;
    }
  }

  private final List<Hunk> left = new ArrayList<>();
  private final List<Hunk> right = new ArrayList<>();

  /** Parses the patch of a file in a pull request, as given by GitHub. */
  static DiffHunks parse(String patch) {
    DiffHunks hunks = new DiffHunks();
    int leftLine = 0;
    int rightLine = 0;
    int leftFirst = 0;
    int rightFirst = 0;
    boolean inHunk = false;
    for (String line : Splitter.on('\n').split(patch)) {
      Matcher header = HUNK_HEADER.matcher(line);
      if (header.find()) {
        if (inHunk) {
          hunks.add(leftFirst, leftLine - 1, rightFirst, rightLine - 1);
        }
        leftLine = leftFirst = Integer.parseInt(header.group(1));
        rightLine = rightFirst = Integer.parseInt(header.group(2));
        inHunk = true;
      } else if (inHunk && line.startsWith("-")) {
        leftLine++;
      } else if (inHunk && line.startsWith("+")) {
        rightLine++;
      } else if (inHunk && line.startsWith(" ")) {
        leftLine++;
        rightLine++;
      }
    }
    if (inHunk) {
      hunks.add(leftFirst, leftLine - 1, rightFirst, rightLine - 1);
    }
    return hunks;
  }

  private void add(int leftFirst, int leftLast, int rightFirst, int rightLast) {
    if (leftLast >= leftFirst) {
      left.add(new Hunk(leftFirst, leftLast));
    }
    if (rightLast >= rightFirst) {
      right.add(new Hunk(rightFirst, rightLast));
    }
  }

  /**
   * Returns whether review comments can be on lines of a side of the diff, which must all be in the
   * same hunk.
   *
   * @param leftSide whether the lines are on the left side, of the base, rather than on the right
   *     side, of the head.
   */
  boolean contains(boolean leftSide, int firstLine, int lastLine) {
    return (leftSide ? left : right)
        .stream().anyMatch(h -> h.contains(firstLine) && h.contains(lastLine));
  }
}
