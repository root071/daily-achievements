// services/evodailyachievements/EvoDailyAchievements.java
package services.evodailyachievements;

import java.util.Calendar;

import l2.commons.threading.RunnableImpl;
import l2.gameserver.ThreadPoolManager;
import l2.gameserver.data.htm.HtmCache;
import l2.gameserver.handler.voicecommands.IVoicedCommandHandler;
import l2.gameserver.handler.voicecommands.VoicedCommandHandler;
import l2.gameserver.listener.actor.OnDeathListener;
import l2.gameserver.model.Creature;
import l2.gameserver.model.GameObjectsStorage;
import l2.gameserver.model.Player;
import l2.gameserver.model.actor.listener.CharListenerList;
import l2.gameserver.model.instances.MonsterInstance;
import l2.gameserver.network.l2.components.ChatType;
import l2.gameserver.network.l2.components.CustomMessage;
import l2.gameserver.network.l2.s2c.ExShowScreenMessage;
import l2.gameserver.network.l2.s2c.NpcHtmlMessage;
import l2.gameserver.network.l2.s2c.Say2;
import l2.gameserver.scripts.Functions;
import l2.gameserver.scripts.ScriptFile;
import l2.gameserver.scripts.Scripts;
import l2.gameserver.utils.ItemFunctions;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


public final class EvoDailyAchievements extends Functions
        implements ScriptFile, OnDeathListener, IVoicedCommandHandler {

    private static final Logger _log = LoggerFactory.getLogger(EvoDailyAchievements.class);

    private static final String VAR_PREFIX = "daily_";
    private static final String TVT_LAST_VAR = "daily_tvt_last"; // YYYYMMDD:millis
    private static final String OLY_LAST_VAR = "daily_oly_last"; // YYYYMMDD:millis

    private static final String[] VOICED_COMMANDS = { "daily" };

    private static final String HTML_MAIN = "/mods/evodailyachievements/evo_daily_main.htm";

    /* ================= ScriptFile ================= */

    @Override
    public void onLoad() {
        EvoDailyAchievementsConfig.load();

        if (!EvoDailyAchievementsConfig.DAILY_ENABLED) {
            _log.info("[EvoDailyAchievements] Disabled by config.");
            return;
        }

        CharListenerList.addGlobal(this);

        VoicedCommandHandler.getInstance().registerVoicedCommandHandler(this);

        _log.info("[EvoDailyAchievements] Loaded. MobGroups=" + EvoDailyAchievementsConfig.MOB_GROUPS.size()
                + ", Raids=" + EvoDailyAchievementsConfig.RAIDS.size());

        long periodMillis = 60_000L;

        if (EvoDailyAchievementsConfig.TVT != null && EvoDailyAchievementsConfig.TVT.enabled) {
            ThreadPoolManager.getInstance().scheduleAtFixedRate(new TvTScanTask(), periodMillis, periodMillis);
            _log.info("[EvoDailyAchievements] TvT scanning task started (interval=" + periodMillis + " ms).");
        }

        // Olympiad scan
        if (EvoDailyAchievementsConfig.OLY != null && EvoDailyAchievementsConfig.OLY.enabled) {
            ThreadPoolManager.getInstance().scheduleAtFixedRate(new OlyScanTask(), periodMillis, periodMillis);
            _log.info("[EvoDailyAchievements] Olympiad scanning task started (interval=" + periodMillis + " ms).");
        }
    }

    @Override
    public void onReload() {
        EvoDailyAchievementsConfig.load();
        _log.info("[EvoDailyAchievements] Reloaded config.");
    }

    @Override
    public void onShutdown() {
    }

    /* ================= OnDeathListener ================= */

    @Override
    public void onDeath(Creature victim, Creature killer) {
        if (!EvoDailyAchievementsConfig.DAILY_ENABLED) {
            return;
        }
        if (killer == null) {
            return;
        }
        Player player = killer.getPlayer();
        if (player == null) {
            return;
        }
        if (!(victim instanceof MonsterInstance)) {
            return;
        }

        MonsterInstance mob = (MonsterInstance) victim;
        int npcId = mob.getNpcId();
        boolean isRaid = mob.isRaid();

        processMobKill(player, npcId, isRaid);
    }

    /* ================= IVoicedCommandHandler (.daily) ================= */

    @Override
    public boolean useVoicedCommand(String command, Player activeChar, String target) {
        if (!EvoDailyAchievementsConfig.DAILY_ENABLED || activeChar == null) {
            return false;
        }

        if ("daily".equalsIgnoreCase(command)) {
            showMainHtml(activeChar);
            return true;
        }
        return false;
    }

    @Override
    public String[] getVoicedCommandList() {
        return VOICED_COMMANDS;
    }

    /* ================= Bypass от HTML ================= */


    public void showHtml() {
        Player player = getSelf();
        if (player == null) {
            return;
        }
        if (!EvoDailyAchievementsConfig.DAILY_ENABLED) {
            player.sendMessage("Daily achievements are disabled.");
            return;
        }
        showMainHtml(player);
    }

    /* ================= Internal logic – Mobs/Raids ================= */

    private static void processMobKill(Player player, int npcId, boolean isRaid) {
        // MobGroups
        for (EvoDailyAchievementsConfig.MobGroup group : EvoDailyAchievementsConfig.MOB_GROUPS) {
            if (containsNpc(group.npcIds, npcId)) {
                incrementAndCheck(player, group.id, group.required, group.reward,
                        "Daily: " + group.name);
            }
        }

        // Raids
        if (isRaid) {
            for (EvoDailyAchievementsConfig.Raid raid : EvoDailyAchievementsConfig.RAIDS) {
                if (raid.npcId == npcId) {
                    incrementAndCheck(player, raid.id, raid.required, raid.reward,
                            "Daily: Raid kill (" + npcId + ")");
                }
            }
        }
    }

    /** Малък helper вместо ArrayUtils.contains за int[] */
    private static boolean containsNpc(int[] array, int npcId) {
        if (array == null) {
            return false;
        }
        for (int id : array) {
            if (id == npcId) {
                return true;
            }
        }
        return false;
    }

    /* ================= Generic daily counter ================= */

    private static void incrementAndCheck(Player player,
                                          String id,
                                          int required,
                                          EvoDailyAchievementsConfig.Reward reward,
                                          String titleForHud) {
        if (player == null || required <= 0 || reward == null || !reward.isValid()) {
            return;
        }

        int today = getTodayYmd();

        if (isDone(player, id, today)) {
            return;
        }

        int current = getCount(player, id, today);
        current++;

        setCount(player, id, today, current);

        if (current >= required) {
            if (!canGiveReward(player, id, today)) {
                player.sendMessage(new CustomMessage("EvoDailyAchievements.AlreadyCompletedIdentity", player));
                return;
            }

            giveReward(player, reward);
            markDone(player, id, today);
            sendHud(player, titleForHud, reward);
        }
    }

    /* ================= Player var helpers ================= */

    private static String counterVarName(String id) {
        return VAR_PREFIX + id + "_cnt";
    }

    private static String doneVarName(String id) {
        return VAR_PREFIX + id + "_done";
    }

    private static int getCount(Player player, String id, int today) {
        String varName = counterVarName(id);
        String value = player.getVar(varName);
        if (value == null || value.isEmpty()) {
            return 0;
        }
        String[] parts = value.split(":");
        if (parts.length != 2) {
            return 0;
        }
        int day;
        int count;
        try {
            day = Integer.parseInt(parts[0]);
            count = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return 0;
        }
        if (day != today) {
            return 0;
        }
        return Math.max(count, 0);
    }

    private static void setCount(Player player, String id, int today, int count) {
        String varName = counterVarName(id);
        String value = today + ":" + Math.max(count, 0);
        player.setVar(varName, value, -1);
    }

    private static boolean isDone(Player player, String id, int today) {
        String varName = doneVarName(id);
        String value = player.getVar(varName);
        if (value == null || value.isEmpty()) {
            return false;
        }
        try {
            int day = Integer.parseInt(value);
            return day == today;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static void markDone(Player player, String id, int today) {
        String varName = doneVarName(id);
        player.setVar(varName, String.valueOf(today), -1);
    }

    private static int getTodayYmd() {
        Calendar c = Calendar.getInstance();
        int year = c.get(Calendar.YEAR);
        int month = c.get(Calendar.MONTH) + 1;
        int day = c.get(Calendar.DAY_OF_MONTH);
        return year * 10000 + month * 100 + day;
    }

    /* ================= Protection: IP / HWID / Account ================= */

    private static String resolveIdentity(Player player) {
        if (player == null) {
            return "0";
        }

        // HWID
        if (EvoDailyAchievementsConfig.CHECK_HWID) {
            try {
                if (player.getNetConnection() != null && player.getNetConnection().getHwid() != null) {
                    return "HWID:" + player.getNetConnection().getHwid();
                }
            } catch (Exception ignored) {
            }
        }

        // IP
        if (EvoDailyAchievementsConfig.CHECK_IP) {
            try {
                String ip = player.getIP();
                if (ip != null && !ip.isEmpty()) {
                    return "IP:" + ip;
                }
            } catch (Exception ignored) {
            }
        }

        // Account
        if (EvoDailyAchievementsConfig.CHECK_ACCOUNT) {
            String account = player.getAccountName();
            if (account != null && !account.isEmpty()) {
                return "ACC:" + account;
            }
        }

        return "OBJ:" + player.getObjectId();
    }

    private static boolean canGiveReward(Player player, String id, int today) {
        String meIdentity = resolveIdentity(player);

        for (Player other : GameObjectsStorage.getAllPlayers()) {
            if (other == null) {
                continue;
            }
            if (other.getObjectId() == player.getObjectId()) {
                continue;
            }
            String otherIdentity = resolveIdentity(other);
            if (!meIdentity.equals(otherIdentity)) {
                continue;
            }
            if (isDone(other, id, today)) {
                return false;
            }
        }
        return true;
    }

    /* ================= Reward + HUD ================= */

    private static void giveReward(Player player, EvoDailyAchievementsConfig.Reward reward) {
        if (reward == null || !reward.isValid()) {
            return;
        }
        ItemFunctions.addItem(player, reward.itemId, reward.count, true);
    }

    private static void sendHud(Player player, String title, EvoDailyAchievementsConfig.Reward reward) {
        String msgText;
        if (reward != null && reward.isValid()) {
            msgText = title + " completed! Reward: " + reward.count + "x " + reward.itemId;
        } else {
            msgText = title + " completed!";
        }

        player.sendPacket(new ExShowScreenMessage(
                msgText,
                5000,
                ExShowScreenMessage.ScreenMessageAlign.TOP_CENTER,
                true));

        player.sendPacket(new Say2(
                player.getObjectId(),
                ChatType.HERO_VOICE,
                "L2 Evo System",
                msgText));
    }

    /* ================= HTML UI (плейсхолдъри) ================= */

    private static void showMainHtml(Player player) {
        int today = getTodayYmd();

        String html = HtmCache.getInstance().getNotNull(HTML_MAIN, player);

        String mobRows = buildMobRows(player, today);
        String raidRows = buildRaidRows(player, today);

        // TvT
        String tvtCur = "0";
        String tvtReq = "0";
        String tvtState = "Disabled";
        String tvtColor = "777777";
        if (EvoDailyAchievementsConfig.TVT != null && EvoDailyAchievementsConfig.TVT.enabled) {
            int cur = getCount(player, EvoDailyAchievementsConfig.TVT.id, today);
            boolean done = isDone(player, EvoDailyAchievementsConfig.TVT.id, today);
            tvtCur = String.valueOf(cur);
            tvtReq = String.valueOf(EvoDailyAchievementsConfig.TVT.required);
            tvtState = done ? "Done" : "Progress";
            tvtColor = done ? "00FF00" : "FF9900";
        }

        String olyCur = "0";
        String olyReq = "0";
        String olyState = "Disabled";
        String olyColor = "777777";
        if (EvoDailyAchievementsConfig.OLY != null && EvoDailyAchievementsConfig.OLY.enabled) {
            int cur = getCount(player, EvoDailyAchievementsConfig.OLY.id, today);
            boolean done = isDone(player, EvoDailyAchievementsConfig.OLY.id, today);
            olyCur = String.valueOf(cur);
            olyReq = String.valueOf(EvoDailyAchievementsConfig.OLY.required);
            olyState = done ? "Done" : "Progress";
            olyColor = done ? "00FF00" : "FF9900";
        }

        html = html.replace("%today%", String.valueOf(today));

        html = html.replace("%mob_rows%", mobRows);
        html = html.replace("%raid_rows%", raidRows);

        html = html.replace("%tvt_cur%", tvtCur);
        html = html.replace("%tvt_req%", tvtReq);
        html = html.replace("%tvt_state%", tvtState);
        html = html.replace("%tvt_color%", tvtColor);

        html = html.replace("%oly_cur%", olyCur);
        html = html.replace("%oly_req%", olyReq);
        html = html.replace("%oly_state%", olyState);
        html = html.replace("%oly_color%", olyColor);

        NpcHtmlMessage msg = new NpcHtmlMessage(player, null);
        msg.setHtml(html);
        player.sendPacket(msg);
    }

    private static String buildMobRows(Player player, int today) {
        if (EvoDailyAchievementsConfig.MOB_GROUPS.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (EvoDailyAchievementsConfig.MobGroup group : EvoDailyAchievementsConfig.MOB_GROUPS) {
            int cur = getCount(player, group.id, today);
            boolean done = isDone(player, group.id, today);
            String color = done ? "00FF00" : "FF9900";
            String state = done ? "Done" : "Progress";
            sb.append("<tr>");
            sb.append("<td>").append(group.name).append("</td>");
            sb.append("<td align=right>").append(cur).append(" / ").append(group.required).append("</td>");
            sb.append("<td align=center><font color=\"").append(color).append("\">").append(state).append("</font></td>");
            sb.append("</tr>");
        }
        return sb.toString();
    }

    private static String buildRaidRows(Player player, int today) {
        if (EvoDailyAchievementsConfig.RAIDS.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (EvoDailyAchievementsConfig.Raid raid : EvoDailyAchievementsConfig.RAIDS) {
            int cur = getCount(player, raid.id, today);
            boolean done = isDone(player, raid.id, today);
            String color = done ? "00FF00" : "FF9900";
            String state = done ? "Done" : "Progress";
            sb.append("<tr>");
            sb.append("<td>").append("Raid ").append(raid.npcId).append("</td>");
            sb.append("<td align=right>").append(cur).append(" / ").append(raid.required).append("</td>");
            sb.append("<td align=center><font color=\"").append(color).append("\">").append(state).append("</font></td>");
            sb.append("</tr>");
        }
        return sb.toString();
    }

    /* ================= TvT scanning task ================= */

    private static final class TvTScanTask extends RunnableImpl {
        @Override
        public void runImpl() {
            if (!EvoDailyAchievementsConfig.DAILY_ENABLED) {
                return;
            }
            if (EvoDailyAchievementsConfig.TVT == null || !EvoDailyAchievementsConfig.TVT.enabled) {
                return;
            }

            int today = getTodayYmd();
            long now = System.currentTimeMillis();
            int intervalMinutes = EvoDailyAchievementsConfig.TVT.intervalMinutes;
            long intervalMillis = intervalMinutes * 60_000L;

            for (Player player : GameObjectsStorage.getAllPlayers()) {
                if (player == null || !player.isOnline()) {
                    continue;
                }

                boolean inTvT = false;
                try {
                    Object result = Scripts.getInstance().callScripts(
                            player,
                            "events.TvT2.PvPEvent",
                            "isEventParticipant");
                    if (result instanceof Boolean) {
                        inTvT = (Boolean) result;
                    }
                } catch (Exception e) {
                    continue;
                }

                if (!inTvT) {
                    continue;
                }

                if (!canCreditTimed(player, today, now, intervalMillis, TVT_LAST_VAR)) {
                    continue;
                }

                incrementAndCheck(
                        player,
                        EvoDailyAchievementsConfig.TVT.id,
                        EvoDailyAchievementsConfig.TVT.required,
                        EvoDailyAchievementsConfig.TVT.reward,
                        "Daily: TvT participation");

                setLastTimed(player, today, now, TVT_LAST_VAR);
            }
        }
    }

    /* ================= Olympiad scanning task ================= */

    private static final class OlyScanTask extends RunnableImpl {
        @Override
        public void runImpl() {
            if (!EvoDailyAchievementsConfig.DAILY_ENABLED) {
                return;
            }
            if (EvoDailyAchievementsConfig.OLY == null || !EvoDailyAchievementsConfig.OLY.enabled) {
                return;
            }

            int today = getTodayYmd();
            long now = System.currentTimeMillis();
            int intervalMinutes = EvoDailyAchievementsConfig.OLY.intervalMinutes;
            long intervalMillis = intervalMinutes * 60_000L;

            for (Player player : GameObjectsStorage.getAllPlayers()) {
                if (player == null || !player.isOnline()) {
                    continue;
                }

                if (!player.isOlyCompetitionStarted()) {
                    continue;
                }

                if (!canCreditTimed(player, today, now, intervalMillis, OLY_LAST_VAR)) {
                    continue;
                }

                incrementAndCheck(
                        player,
                        EvoDailyAchievementsConfig.OLY.id,
                        EvoDailyAchievementsConfig.OLY.required,
                        EvoDailyAchievementsConfig.OLY.reward,
                        "Daily: Olympiad participation");

                setLastTimed(player, today, now, OLY_LAST_VAR);
            }
        }
    }

    /* ================= Shared timed-credit helpers (TvT / Oly) ================= */

    private static boolean canCreditTimed(Player player, int today, long now, long intervalMillis, String varName) {
        String value = player.getVar(varName);
        if (value == null || value.isEmpty()) {
            return true;
        }
        String[] parts = value.split(":");
        if (parts.length != 2) {
            return true;
        }
        try {
            int day = Integer.parseInt(parts[0]);
            long lastMillis = Long.parseLong(parts[1]);
            if (day != today) {
                return true;
            }
            return (now - lastMillis) >= intervalMillis;
        } catch (NumberFormatException e) {
            return true;
        }
    }

    private static void setLastTimed(Player player, int today, long now, String varName) {
        player.setVar(varName, today + ":" + now, -1);
    }
}
