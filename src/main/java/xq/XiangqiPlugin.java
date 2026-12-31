package xq;

import java.util.*;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

public class XiangqiPlugin extends JavaPlugin implements Listener {
    private static final int MOVE_SECONDS = 120;

    private static final class Holder implements InventoryHolder {
        Inventory inv;
        @Override public Inventory getInventory() { return inv; }
    }

    private static final class Match {
        UUID red, black;
        String redName, blackName;
        int total, game = 1, left = MOVE_SECONDS, sel = -1;
        double redScore, blackScore;
        char[][] board = Rules.start();
        boolean redTurn = true;
        final BossBar bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        UUID turn() { return redTurn ? red : black; }
    }

    private record Invite(UUID from, int total, long expires) {}

    private final Map<UUID, Match> matches = new HashMap<>();   // 兩位玩家都指向同一場
    private final Map<UUID, Invite> invites = new HashMap<>();  // key = 被邀請者
    private final LinkedHashSet<UUID> queue = new LinkedHashSet<>(); // 排隊配對（固定 1 局）
    private NamespacedKey backup;

    @Override public void onEnable() {
        backup = new NamespacedKey(this, "backup");
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getOnlinePlayers().forEach(this::restore);
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 20, 20);
    }

    @Override public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (isOpen(p)) { p.closeInventory(); restore(p); }
            Match g = matches.get(p.getUniqueId());
            if (g != null) p.hideBossBar(g.bar);
        }
    }

    @Override public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) return true;
        UUID id = p.getUniqueId();
        Match g = matches.get(id);
        if (a.length == 0) {
            if (g == null) return false;
            open(p, g);
            return true;
        }
        switch (a[0].toLowerCase()) {
            case "leave" -> {
                if (g == null) p.sendMessage(queue.remove(id) ? "已離開象棋列隊" : "你沒有在對局或列隊中");
                else end(g, p.getName() + " 離開了決鬥，" + (id.equals(g.red) ? g.blackName : g.redName) + " 獲勝！");
            }
            case "queue" -> joinQueue(p);
            case "accept" -> accept(p);
            case "deny" -> {
                Invite v = invites.remove(id);
                if (v == null) p.sendMessage("沒有邀請");
                else {
                    p.sendMessage("已拒絕");
                    Player from = Bukkit.getPlayer(v.from());
                    if (from != null) from.sendMessage(p.getName() + " 拒絕了你的決鬥");
                }
            }
            default -> invite(p, a);
        }
        return true;
    }

    private void invite(Player p, String[] a) {
        Player t = Bukkit.getPlayerExact(a[0]);
        if (t == null || t.equals(p)) { p.sendMessage("找不到這位玩家（也不能挑戰自己）"); return; }
        if (matches.containsKey(p.getUniqueId()) || matches.containsKey(t.getUniqueId())) {
            p.sendMessage("你或對方正在對局中");
            return;
        }
        int total = 1;
        if (a.length > 1) {
            try { total = Integer.parseInt(a[1]); } catch (NumberFormatException e) { total = 0; }
            if (total < 1 || total > 99) { p.sendMessage("局數請輸入 1 到 99"); return; }
        }
        invites.put(t.getUniqueId(), new Invite(p.getUniqueId(), total, System.currentTimeMillis() + 60_000));
        p.sendMessage("已向 " + t.getName() + " 發起決鬥（" + total + " 局）");
        t.sendMessage(Component.text(p.getName() + " 向你發起象棋決鬥（" + total + " 局） ", NamedTextColor.GOLD)
                .append(Component.text("[接受] ", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/chess accept")))
                .append(Component.text("[拒絕]", NamedTextColor.RED).clickEvent(ClickEvent.runCommand("/chess deny"))));
    }

    private void accept(Player p) {
        Invite v = invites.remove(p.getUniqueId());
        Player from = v == null ? null : Bukkit.getPlayer(v.from());
        if (from == null || System.currentTimeMillis() > v.expires()) { p.sendMessage("沒有有效的邀請"); return; }
        if (matches.containsKey(from.getUniqueId()) || matches.containsKey(p.getUniqueId())) {
            p.sendMessage("你或對方正在對局中");
            return;
        }
        start(from, p, v.total());
    }

    private void joinQueue(Player p) {
        UUID id = p.getUniqueId();
        if (matches.containsKey(id)) { p.sendMessage("你正在對局中"); return; }
        if (queue.remove(id)) { p.sendMessage("已離開象棋列隊"); return; }
        Iterator<UUID> it = queue.iterator();
        while (it.hasNext()) {
            Player other = Bukkit.getPlayer(it.next());
            it.remove();
            if (other == null || matches.containsKey(other.getUniqueId())) continue;
            boolean otherRed = Math.random() < 0.5;
            start(otherRed ? other : p, otherRed ? p : other, 1);
            return;
        }
        queue.add(id);
        p.sendMessage(Component.text("已加入象棋列隊，等待對手中… ", NamedTextColor.GOLD)
                .append(button("[取消排隊]", NamedTextColor.RED, "/chess leave")));
    }

    private void start(Player red, Player black, int total) {
        Match g = new Match();
        g.red = red.getUniqueId(); g.redName = red.getName();
        g.black = black.getUniqueId(); g.blackName = black.getName();
        g.total = total;
        queue.remove(g.red); queue.remove(g.black);
        matches.put(g.red, g);
        matches.put(g.black, g);
        for (Player x : new Player[]{red, black}) {
            x.showBossBar(g.bar);
            x.sendMessage("決鬥開始！紅方 " + g.redName + "，黑方 " + g.blackName);
            leaveHint(x);
            open(x, g);
        }
        updateBar(g);
    }

    private static Component button(String text, NamedTextColor color, String command) {
        return Component.text(text, color).clickEvent(ClickEvent.runCommand(command));
    }

    private void leaveHint(Player p) {
        p.sendMessage(Component.text("輸入 /chess 重開棋盤，/chess leave 認輸離開 ", NamedTextColor.GRAY)
                .append(button("[開棋盤] ", NamedTextColor.GREEN, "/chess"))
                .append(button("[認輸離開]", NamedTextColor.RED, "/chess leave")));
    }

    @Override public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length != 1) return List.of();
        List<String> out = new ArrayList<>(List.of("queue", "leave", "accept", "deny"));
        Bukkit.getOnlinePlayers().forEach(x -> { if (!x.equals(s)) out.add(x.getName()); });
        out.removeIf(x -> !x.toLowerCase().startsWith(a[0].toLowerCase()));
        return out;
    }

    private void tick() {
        for (Match g : new HashSet<>(matches.values())) {
            if (--g.left <= 0) {
                say(g, (g.redTurn ? g.redName : g.blackName) + " 超時！");
                finishGame(g, !g.redTurn);
            } else updateBar(g);
        }
    }

    private void updateBar(Match g) {
        g.bar.name(Component.text(String.format("第 %d/%d 局｜紅 %s %s : %s %s 黑｜輪到%s %d:%02d",
                g.game, g.total, g.redName, score(g.redScore), score(g.blackScore), g.blackName,
                g.redTurn ? "紅方" : "黑方", g.left / 60, g.left % 60)));
        g.bar.progress(Math.max(0f, g.left / (float) MOVE_SECONDS));
        g.bar.color(g.redTurn ? BossBar.Color.RED : BossBar.Color.PURPLE);
    }

    private static String score(double d) { return String.valueOf((int) d); }

    private void finishGame(Match g, boolean redWon) {
        if (redWon) g.redScore++; else g.blackScore++;
        String winner = redWon ? g.redName : g.blackName;
        say(g, "第 " + g.game + " 局：" + winner + " 勝");
        int remaining = g.total - g.game;
        if (remaining == 0 || Math.abs(g.redScore - g.blackScore) > remaining) {
            String result = g.redScore == g.blackScore ? "平手"
                    : (g.redScore > g.blackScore ? g.redName : g.blackName) + " 贏得決鬥";
            end(g, result + "（" + score(g.redScore) + " : " + score(g.blackScore) + "）");
            return;
        }
        // 下一局交換紅黑
        UUID u = g.red; g.red = g.black; g.black = u;
        String n = g.redName; g.redName = g.blackName; g.blackName = n;
        double d = g.redScore; g.redScore = g.blackScore; g.blackScore = d;
        g.game++;
        g.board = Rules.start();
        g.redTurn = true; g.sel = -1; g.left = MOVE_SECONDS;
        refresh(g);
        updateBar(g);
    }

    private void end(Match g, String message) {
        say(g, message);
        for (UUID id : new UUID[]{g.red, g.black}) {
            matches.remove(id);
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            p.hideBossBar(g.bar);
            // 延後一 tick，避免在點擊事件中關閉介面
            Bukkit.getScheduler().runTask(this, () -> { if (isOpen(p)) p.closeInventory(); });
        }
    }

    private boolean isOpen(Player p) {
        return p.getOpenInventory().getTopInventory().getHolder() instanceof Holder;
    }

    private void open(Player p, Match g) {
        if (p.isDead()) return;
        Holder h = new Holder();
        h.inv = Bukkit.createInventory(h, 54,
                Component.text("\uE000\uE001", NamedTextColor.WHITE).font(Key.key("xq", "gui")));
        if (p.openInventory(h.inv) == null) return;
        if (!p.getPersistentDataContainer().has(backup))
            p.getPersistentDataContainer().set(backup, PersistentDataType.BYTE_ARRAY,
                    ItemStack.serializeItemsAsBytes(p.getInventory().getStorageContents()));
        render(p, g);
    }

    private void restore(Player p) {
        byte[] data = p.getPersistentDataContainer().get(backup, PersistentDataType.BYTE_ARRAY);
        if (data == null) return;
        p.getInventory().setStorageContents(ItemStack.deserializeItemsFromBytes(data));
        p.getPersistentDataContainer().remove(backup);
    }

    private void render(Player p, Match g) {
        boolean flip = p.getUniqueId().equals(g.black);
        for (int slot = 0; slot < 90; slot++) {
            ItemStack it = icon(g, flip ? 89 - slot : slot);
            if (slot < 54) p.getOpenInventory().getTopInventory().setItem(slot, it);
            else p.getInventory().setItem(slot < 81 ? slot - 45 : slot - 81, it);
        }
    }

    private ItemStack icon(Match g, int cell) {
        char ch = g.board[cell / 9][cell % 9];
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta m = it.getItemMeta();
        String model = "empty", name = " ";
        NamedTextColor color = NamedTextColor.GRAY;
        if (ch != '.') {
            boolean isRed = Rules.isRed(ch);
            char type = Character.toLowerCase(ch);
            model = (isRed ? "r_" : "b_") + type;
            name = String.valueOf((isRed ? "帥仕相傌俥炮兵" : "將士象馬車砲卒").charAt("kaehrcp".indexOf(type)));
            color = isRed ? NamedTextColor.RED : NamedTextColor.DARK_GRAY;
        }
        m.setItemModel(new NamespacedKey("xq", model));
        if (ch == '.') m.setHideTooltip(true);
        if (g.sel >= 0 && Rules.legal(g.board, g.sel / 9, g.sel % 9, cell / 9, cell % 9)) {
            if (ch == '.') { // 可走的空位
                m.setItemModel(NamespacedKey.minecraft("lime_dye"));
                m.setHideTooltip(false);
                name = "可以走這裡";
                color = NamedTextColor.GREEN;
            } else { // 可吃的棋子
                name += "（可吃）";
                m.setEnchantmentGlintOverride(true);
            }
        }
        m.displayName(Component.text(name, color).decoration(TextDecoration.ITALIC, false));
        
        if (cell == g.sel) m.setEnchantmentGlintOverride(true);
        it.setItemMeta(m);
        return it;
    }

    private void refresh(Match g) {
        for (UUID id : new UUID[]{g.red, g.black}) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && isOpen(p)) render(p, g);
        }
    }

    private void say(Match g, String msg) {
        for (UUID id : new UUID[]{g.red, g.black}) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.sendMessage(Component.text(msg, NamedTextColor.GOLD));
        }
    }

    @EventHandler public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder)) return;
        e.setCancelled(true);
        Player p = (Player) e.getWhoClicked();
        Match g = matches.get(p.getUniqueId());
        int slot = e.getRawSlot();
        if (g == null || slot < 0 || slot >= 90 || !e.isLeftClick() || e.isShiftClick()) return;
        if (!p.getUniqueId().equals(g.turn())) { p.sendMessage("還沒輪到你"); return; }
        int cell = p.getUniqueId().equals(g.black) ? 89 - slot : slot;
        int r = cell / 9, c = cell % 9;
        char ch = g.board[r][c];
        if (ch != '.' && Rules.isRed(ch) == g.redTurn) { g.sel = cell; refresh(g); return; }
        if (g.sel < 0) return;
        int fr = g.sel / 9, fc = g.sel % 9;
        if (!Rules.legal(g.board, fr, fc, r, c)) { p.sendMessage(Rules.why(g.board, fr, fc, r, c)); return; }
        g.board[r][c] = g.board[fr][fc];
        g.board[fr][fc] = '.';
        g.sel = -1;
        g.redTurn = !g.redTurn;
        g.left = MOVE_SECONDS;
        refresh(g);
        updateBar(g);
        if (Rules.countMoves(g.board, g.redTurn) == 0) finishGame(g, !g.redTurn);
        else if (Rules.inCheck(g.board, g.redTurn)) say(g, "將軍！");
    }

    @EventHandler public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    @EventHandler public void onClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder)) return;
        Player p = (Player) e.getPlayer();
        restore(p);
        if (e.getReason() == InventoryCloseEvent.Reason.PLAYER && matches.containsKey(p.getUniqueId())) leaveHint(p);
    }

    @EventHandler public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && p.getPersistentDataContainer().has(backup)) e.setCancelled(true);
    }

    @EventHandler public void onDeath(PlayerDeathEvent e) {
        if (!e.getEntity().getPersistentDataContainer().has(backup)) return;
        e.getDrops().clear();           // 避免掉出棋子，重生時還原原背包
        e.setKeepInventory(true);
    }

    @EventHandler public void onRespawn(PlayerRespawnEvent e) {
        Bukkit.getScheduler().runTask(this, () -> restore(e.getPlayer()));
    }

    @EventHandler public void onJoin(PlayerJoinEvent e) { restore(e.getPlayer()); }

    @EventHandler public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        invites.remove(p.getUniqueId());
        queue.remove(p.getUniqueId());
        Match g = matches.get(p.getUniqueId());
        if (g != null) end(g, p.getName() + " 離線，對手獲勝");
        if (isOpen(p)) p.closeInventory();
        restore(p);
    }
}
