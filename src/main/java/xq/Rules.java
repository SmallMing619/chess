package xq;

/** 盤面 b[列][行]：列 0 為黑方底線，9 為紅方底線。大寫紅、小寫黑。 */
public final class Rules {
    public static char[][] start() {
        String[] s = {"rheakaehr", ".........", ".c.....c.", "p.p.p.p.p", ".........",
                      ".........", "P.P.P.P.P", ".C.....C.", ".........", "RHEAKAEHR"};
        char[][] b = new char[10][];
        for (int i = 0; i < 10; i++) b[i] = s[i].toCharArray();
        return b;
    }

    public static boolean isRed(char p) { return Character.isUpperCase(p); }

    static int between(char[][] b, int r, int c, int tr, int tc) {
        int dr = Integer.signum(tr - r), dc = Integer.signum(tc - c), n = 0;
        for (r += dr, c += dc; r != tr || c != tc; r += dr, c += dc)
            if (b[r][c] != '.') n++;
        return n;
    }

    /** 只檢查棋子走法，不管走後是否被將軍。 */
    static boolean shape(char[][] b, int r, int c, int tr, int tc) {
        char p = b[r][c], t = b[tr][tc];
        if (p == '.' || (r == tr && c == tc) || (t != '.' && isRed(t) == isRed(p))) return false;
        boolean red = isRed(p);
        int dr = tr - r, dc = tc - c, ar = Math.abs(dr), ac = Math.abs(dc);
        boolean palace = tc >= 3 && tc <= 5 && (red ? tr >= 7 : tr <= 2);
        boolean home = red ? tr >= 5 : tr <= 4;
        boolean line = r == tr || c == tc;
        switch (Character.toLowerCase(p)) {
            case 'k':
                if (Character.toLowerCase(t) == 'k' && c == tc) return between(b, r, c, tr, tc) == 0;
                return palace && ar + ac == 1;
            case 'a': return palace && ar == 1 && ac == 1;
            case 'e': return home && ar == 2 && ac == 2 && b[r + dr / 2][c + dc / 2] == '.';
            case 'h':
                if (ar == 2 && ac == 1) return b[r + dr / 2][c] == '.';
                return ar == 1 && ac == 2 && b[r][c + dc / 2] == '.';
            case 'r': return line && between(b, r, c, tr, tc) == 0;
            case 'c': return line && between(b, r, c, tr, tc) == (t == '.' ? 0 : 1);
            case 'p':
                if (dc == 0) return dr == (red ? -1 : 1);
                boolean crossed = red ? r <= 4 : r >= 5;
                return crossed && dr == 0 && ac == 1;
            default: return false;
        }
    }

    public static boolean inCheck(char[][] b, boolean red) {
        char k = red ? 'K' : 'k';
        for (int kr = 0; kr < 10; kr++)
            for (int kc = 0; kc < 9; kc++) {
                if (b[kr][kc] != k) continue;
                for (int r = 0; r < 10; r++)
                    for (int c = 0; c < 9; c++)
                        if (b[r][c] != '.' && isRed(b[r][c]) != red && shape(b, r, c, kr, kc)) return true;
                return false;
            }
        return true;
    }

    public static boolean legal(char[][] b, int r, int c, int tr, int tc) {
        if (!shape(b, r, c, tr, tc)) return false;
        char p = b[r][c], t = b[tr][tc];
        b[tr][tc] = p; b[r][c] = '.';
        boolean ok = !inCheck(b, isRed(p));
        b[r][c] = p; b[tr][tc] = t;
        return ok;
    }

    /** 走法不合法時，給玩家看的原因。 */
    public static String why(char[][] b, int r, int c, int tr, int tc) {
        if (shape(b, r, c, tr, tc)) return "不能走：走完會被將軍（或將帥照面）";
        return switch (Character.toLowerCase(b[r][c])) {
            case 'k' -> "將帥只能在九宮內直走一格";
            case 'a' -> "士只能在九宮內斜走一格";
            case 'e' -> "象走田字、不能過河，田中心有子就塞象眼";
            case 'h' -> "馬走日字，旁邊緊鄰的棋子會蹩馬腿";
            case 'r' -> "車只能直走，中間不能有子";
            case 'c' -> "炮直走時中間不能有子，吃子要剛好隔一個";
            case 'p' -> "兵卒只能前進一格，過河後才能橫走";
            default -> "不能這樣走";
        };
    }

    public static int countMoves(char[][] b, boolean red) {
        int n = 0;
        for (int r = 0; r < 10; r++)
            for (int c = 0; c < 9; c++) {
                if (b[r][c] == '.' || isRed(b[r][c]) != red) continue;
                for (int tr = 0; tr < 10; tr++)
                    for (int tc = 0; tc < 9; tc++)
                        if (legal(b, r, c, tr, tc)) n++;
            }
        return n;
    }
}
