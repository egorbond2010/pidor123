package com.saturnx.chatmod.detect;

public final class Levenshtein {
    private Levenshtein() {}

    public static int distance(String a, String b, int maxThreshold) {
        if (a == null || b == null) return Integer.MAX_VALUE;
        int n = a.length();
        int m = b.length();
        if (Math.abs(n - m) > maxThreshold) return maxThreshold + 1;
        if (n == 0) return m;
        if (m == 0) return n;

        int[] prev = new int[m + 1];
        int[] cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;

        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            int minRow = cur[0];
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                int cost = (ca == b.charAt(j - 1)) ? 0 : 1;
                int v = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                cur[j] = v;
                if (v < minRow) minRow = v;
            }
            if (minRow > maxThreshold) return maxThreshold + 1;
            int[] tmp = prev;
            prev = cur;
            cur = tmp;
        }

        return prev[m];
    }
}
