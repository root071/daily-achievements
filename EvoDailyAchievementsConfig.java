// services/evodailyachievements/EvoDailyAchievementsConfig.java
package services.evodailyachievements;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import l2.commons.configuration.ExProperties;
import l2.gameserver.Config;

public final class EvoDailyAchievementsConfig {

    private static final String CONFIG_FILE = "config/services/EvoDailyAchievements.properties";

    public static boolean DAILY_ENABLED;

    public static boolean CHECK_HWID;
    public static boolean CHECK_IP;
    public static boolean CHECK_ACCOUNT;

    public static final List<MobGroup> MOB_GROUPS = new ArrayList<>();
    public static final List<Raid> RAIDS = new ArrayList<>();
    public static TvTConfig TVT;
    public static OlyConfig OLY;

    public static final class Reward {
        public final int itemId;
        public final long count;

        public Reward(int itemId, long count) {
            this.itemId = itemId;
            this.count = count;
        }

        public boolean isValid() {
            return itemId > 0 && count > 0;
        }
    }

    public static final class MobGroup {
        public final String id;         // internal id: "mobgroup1"
        public final String name;       // за съобщения, напр. "Varka"
        public final int[] npcIds;
        public final int required;
        public final Reward reward;

        public MobGroup(String id, String name, int[] npcIds, int required, Reward reward) {
            this.id = id;
            this.name = name;
            this.npcIds = npcIds;
            this.required = required;
            this.reward = reward;
        }
    }

    public static final class Raid {
        public final String id;         // internal id: "raid1"
        public final int npcId;
        public final int required;
        public final Reward reward;

        public Raid(String id, int npcId, int required, Reward reward) {
            this.id = id;
            this.npcId = npcId;
            this.required = required;
            this.reward = reward;
        }
    }

    public static final class TvTConfig {
        public final String id = "tvt";
        public final int required;
        public final Reward reward;
        public final boolean enabled;
        public final int intervalMinutes;

        public TvTConfig(boolean enabled, int required, int intervalMinutes, Reward reward) {
            this.enabled = enabled;
            this.required = required;
            this.intervalMinutes = intervalMinutes;
            this.reward = reward;
        }
    }

    public static final class OlyConfig {
        public final String id = "oly";
        public final int required;
        public final Reward reward;
        public final boolean enabled;
        public final int intervalMinutes;

        public OlyConfig(boolean enabled, int required, int intervalMinutes, Reward reward) {
            this.enabled = enabled;
            this.required = required;
            this.intervalMinutes = intervalMinutes;
            this.reward = reward;
        }
    }

    private EvoDailyAchievementsConfig() {
    }

    public static void load() {
        MOB_GROUPS.clear();
        RAIDS.clear();
        TVT = null;
        OLY = null;

        ExProperties props = loadProperties(CONFIG_FILE);

        DAILY_ENABLED = props.getProperty("DailyAchievementsEnabled", true);

        CHECK_HWID = props.getProperty("DailyCheckHWID", true);
        CHECK_IP = props.getProperty("DailyCheckIP", false);
        CHECK_ACCOUNT = props.getProperty("DailyCheckAccount", false);

        // Mob groups
        int mobGroups = props.getProperty("DailyMobGroups", 0);
        for (int i = 1; i <= mobGroups; i++) {
            String groupPrefix = "DailyMobGroup" + i;

            String name = props.getProperty(groupPrefix + ".Name", "MobGroup" + i);
            int[] ids = parseIntList(props.getProperty(groupPrefix + ".NpcIds", ""));
            int required = props.getProperty(groupPrefix + ".Required", 0);
            Reward reward = parseReward(props.getProperty(groupPrefix + ".Reward", ""));

            if (ids.length == 0 || required <= 0 || !reward.isValid()) {
                continue;
            }
            MOB_GROUPS.add(new MobGroup("mobgroup" + i, name, ids, required, reward));
        }

        // Raids
        int raidsCount = props.getProperty("DailyRaids", 0);
        for (int i = 1; i <= raidsCount; i++) {
            String raidPrefix = "DailyRaid" + i;

            int npcId = props.getProperty(raidPrefix + ".NpcId", 0);
            int required = props.getProperty(raidPrefix + ".Required", 0);
            Reward reward = parseReward(props.getProperty(raidPrefix + ".Reward", ""));

            if (npcId <= 0 || required <= 0 || !reward.isValid()) {
                continue;
            }
            RAIDS.add(new Raid("raid" + i, npcId, required, reward));
        }

        // TvT
        boolean tvtEnabled = props.getProperty("DailyTvT.Enabled", false);
        int tvtRequired = props.getProperty("DailyTvT.Required", 0);
        int tvtInterval = props.getProperty("DailyTvT.IntervalMinutes", 15);
        Reward tvtReward = parseReward(props.getProperty("DailyTvT.Reward", ""));
        if (tvtEnabled && tvtRequired > 0 && tvtReward.isValid() && tvtInterval > 0) {
            TVT = new TvTConfig(true, tvtRequired, tvtInterval, tvtReward);
        } else {
            TVT = new TvTConfig(false, 0, 0, new Reward(0, 0));
        }

        // Olympiad
        boolean olyEnabled = props.getProperty("DailyOlympiad.Enabled", false);
        int olyRequired = props.getProperty("DailyOlympiad.Required", 0);
        int olyInterval = props.getProperty("DailyOlympiad.IntervalMinutes", 10);
        Reward olyReward = parseReward(props.getProperty("DailyOlympiad.Reward", ""));
        if (olyEnabled && olyRequired > 0 && olyReward.isValid() && olyInterval > 0) {
            OLY = new OlyConfig(true, olyRequired, olyInterval, olyReward);
        } else {
            OLY = new OlyConfig(false, 0, 0, new Reward(0, 0));
        }
    }

    private static ExProperties loadProperties(String filename) {
        ExProperties result = new ExProperties();
        try {
            File file = new File(Config.DATAPACK_ROOT, filename);
            if (!file.exists()) {
                return result;
            }
            try (InputStream is = new FileInputStream(file)) {
                result.load(is);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return result;
    }

    private static int[] parseIntList(String value) {
        value = value == null ? "" : value.trim();
        if (value.isEmpty()) {
            return new int[0];
        }
        String[] tokens = value.split(",");
        List<Integer> tmp = new ArrayList<>(tokens.length);
        for (String token : tokens) {
            String t = token.trim();
            if (t.isEmpty()) {
                continue;
            }
            try {
                tmp.add(Integer.parseInt(t));
            } catch (NumberFormatException e) {
                // ignore bad value
            }
        }
        int[] result = new int[tmp.size()];
        for (int i = 0; i < tmp.size(); i++) {
            result[i] = tmp.get(i);
        }
        return result;
    }

    private static Reward parseReward(String value) {
        value = value == null ? "" : value.trim();
        if (value.isEmpty()) {
            return new Reward(0, 0);
        }
        String[] parts = value.split(",");
        if (parts.length < 2) {
            return new Reward(0, 0);
        }
        int itemId;
        long count;
        try {
            itemId = Integer.parseInt(parts[0].trim());
            count = Long.parseLong(parts[1].trim());
        } catch (NumberFormatException e) {
            return new Reward(0, 0);
        }
        return new Reward(itemId, count);
    }
}
