package com.quguan.radar;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/** 演示模式：在手机本地合成粉丝数据，不访问抖音，用于体验完整流程 */
public class DemoData {

    private static final String[] A = {"小", "阿", "大", "老", "爱吃的", "熬夜的", "努力的", "冲浪的", "早睡的", "会飞的", "一只", "快乐", "佛系", "元气", "暴躁"};
    private static final String[] B = {"柠檬", "猫", "鱼", "月亮", "西瓜", "橙子", "奶茶", "蜗牛", "星星", "海风", "栗子", "土豆", "小熊", "汽水", "云朵", "橘子", "鹿", "鲸鱼", "桃子", "蘑菇"};
    private static final String[] C = {"", "", "", "酱", "君", "呀", "不酸", "爱睡觉", "真香", "要暴富", "长胖了", "在发光", "冲冲冲"};

    private static final Random rnd = new Random();
    private static final Set<String> used = new HashSet<>();
    private static int seq = 0;

    public static Store.User demoUser() {
        Store.User u = new Store.User();
        u.secUid = "DEMO_SELF";
        u.nickname = "抖音用户_演示";
        u.uniqueId = "demo_2026";
        return u;
    }

    private static Store.Fan makeFan(int i, String tag) {
        String name = "";
        for (int t = 0; t < 30; t++) {
            name = A[(i * 7 + t * 3 + rnd.nextInt(5)) % A.length]
                    + B[(i * 3 + t * 5 + rnd.nextInt(7)) % B.length]
                    + C[(i + t * 3) % C.length];
            if (!used.contains(name)) break;
        }
        used.add(name);
        seq++;
        String id = tag + String.format(Locale.US, "%04d", seq);

        Store.Fan f = new Store.Fan();
        f.secUid = "DEMO" + id.toUpperCase(Locale.US);
        f.uid = String.valueOf(900000 + seq);
        f.nickname = name;
        f.uniqueId = "dy_" + id;
        return f;
    }

    private static List<Store.Fan> gen(int count, String tag) {
        List<Store.Fan> out = new ArrayList<>();
        for (int i = 0; i < count; i++) out.add(makeFan(i, tag));
        return out;
    }

    /** 生成三份历史快照（7 天前、3 天前、18 小时前），打开就有取关记录可看 */
    public static void seed(Store store) {
        used.clear();
        seq = 0;
        store.clearAll(false);
        store.setDemo(true);

        long now = System.currentTimeMillis();
        long day = 86400000L;

        List<Store.Fan> first = gen(186, "a");
        store.saveSnapshot(first, now - 7 * day, "demo");

        List<Store.Fan> second = new ArrayList<>(first);
        for (int i = 0; i < 3; i++) second.remove(rnd.nextInt(second.size()));
        second.add(makeFan(900, "b"));
        second.add(makeFan(901, "b"));
        store.saveSnapshot(second, now - 3 * day, "demo");

        List<Store.Fan> third = new ArrayList<>(second);
        for (int i = 0; i < 4; i++) third.remove(rnd.nextInt(third.size()));
        third.add(makeFan(920, "c"));
        third.add(makeFan(921, "c"));
        third.add(makeFan(922, "c"));
        store.saveSnapshot(third, now - 18 * 3600000L, "demo");

        store.setUser(demoUser());
    }

    /** 模拟一次同步：随机掉 1~3 位、新增 0~2 位 */
    public static Store.DiffResult nextSync(Store store) {
        Store.Snapshot latest = store.latest();
        List<Store.Fan> pool = new ArrayList<>();
        if (latest != null) pool.addAll(latest.fans);

        int drop = Math.min(pool.size(), 1 + rnd.nextInt(3));
        for (int i = 0; i < drop && !pool.isEmpty(); i++) pool.remove(rnd.nextInt(pool.size()));

        int add = rnd.nextInt(3);
        for (int i = 0; i < add; i++) pool.add(makeFan(1000 + seq + i, "n"));

        return store.saveSnapshot(pool, System.currentTimeMillis(), "demo");
    }
}
