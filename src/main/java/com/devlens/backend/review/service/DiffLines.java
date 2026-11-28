package com.devlens.backend.review.service;

import java.util.NavigableSet;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Unified diff'te gorunen satirlarin yeni dosyadaki numaralari (eklenen ve baglam satirlari). */
final class DiffLines {

    private static final Pattern HUNK_HEADER =
            Pattern.compile("^@@ -\\d+(?:,(\\d{1,9}))? \\+(\\d{1,9})(?:,(\\d{1,9}))? @@");

    private DiffLines() {
    }

    static NavigableSet<Integer> newFileLineNumbers(String patch) {
        NavigableSet<Integer> numbers = new TreeSet<>();
        int oldLeft = 0;
        int newLeft = 0;
        int number = 0;

        for (String line : patch.split("\n", -1)) {
            if (oldLeft <= 0 && newLeft <= 0) {
                Matcher header = HUNK_HEADER.matcher(line);
                if (header.find()) {
                    oldLeft = count(header.group(1));
                    number = Integer.parseInt(header.group(2));
                    newLeft = count(header.group(3));
                }
                continue;
            }

            char marker = line.isEmpty() ? ' ' : line.charAt(0);
            if (marker == '\\') { // "\ No newline at end of file"
                continue;
            }
            if (marker == '-') {
                oldLeft--;
                continue;
            }
            if (marker != '+') {
                oldLeft--;
            }
            numbers.add(number++);
            newLeft--;
        }
        return numbers;
    }

    private static int count(String value) {
        return value == null ? 1 : Integer.parseInt(value);
    }
}
