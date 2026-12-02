package com.amigoscode.batching.demo;

import java.util.Arrays;
import java.util.List;

/** Prints rows as a plain text table. The first row is the header. */
final class Table {

    private Table() {
    }

    /** {@code rightAligned} are the column numbers to align to the right (the numbers). */
    static void print(List<String[]> rows, int... rightAligned) {
        if (rows.size() == 1) {
            System.out.println("  (nothing)");
            return;
        }
        int[] widths = new int[rows.getFirst().length];
        for (String[] row : rows) {
            for (int c = 0; c < row.length; c++) {
                widths[c] = Math.max(widths[c], row[c].length());
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            StringBuilder line = new StringBuilder("  ");
            for (int c = 0; c < widths.length; c++) {
                int column = c;
                boolean right = r > 0 && Arrays.stream(rightAligned).anyMatch(n -> n == column);
                line.append(String.format("%" + (right ? "" : "-") + widths[c] + "s", rows.get(r)[c])).append("  ");
            }
            System.out.println(line.toString().stripTrailing());
            if (r == 0) {
                StringBuilder rule = new StringBuilder("  ");
                for (int width : widths) {
                    rule.append("-".repeat(width)).append("  ");
                }
                System.out.println(rule.toString().stripTrailing());
            }
        }
    }
}
