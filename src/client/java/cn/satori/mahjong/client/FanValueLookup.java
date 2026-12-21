package cn.satori.mahjong.client;

import java.util.Map;
import java.util.function.Function;

/** Exact fan name normalization and fan-value lookup tables aligned with Unity FanText dictionaries. */
final class FanValueLookup {
    record FanEntry(String name, String value) {}

    private static final String SUFFIX_MENQING = "（门清）";
    private static final String SUFFIX_SHIXIA = "（食下）";

    static final Map<String, Integer> GUOBIAO_FAN =
            Map.ofEntries(
                    // 88番
                    Map.entry("大四喜", 88), Map.entry("大三元", 88), Map.entry("绿一色", 88),
                    Map.entry("九莲宝灯", 88), Map.entry("四杠", 88), Map.entry("连七对", 88),
                    Map.entry("十三幺", 88),
                    // 64番
                    Map.entry("清幺九", 64), Map.entry("小四喜", 64), Map.entry("小三元", 64),
                    Map.entry("字一色", 64), Map.entry("四暗刻", 64), Map.entry("一色双龙会", 64),
                    // 48番
                    Map.entry("一色四同顺", 48), Map.entry("一色四节高", 48),
                    // 32番
                    Map.entry("一色四步高", 32), Map.entry("三杠", 32), Map.entry("混幺九", 32),
                    // 24番
                    Map.entry("七对", 24), Map.entry("七星不靠", 24), Map.entry("全双刻", 24),
                    Map.entry("清一色", 24), Map.entry("一色三同顺", 24), Map.entry("一色三节高", 24),
                    Map.entry("全大", 24), Map.entry("全中", 24), Map.entry("全小", 24),
                    // 16番
                    Map.entry("清龙", 16), Map.entry("三色双龙会", 16), Map.entry("一色三步高", 16),
                    Map.entry("全带五", 16), Map.entry("三同刻", 16), Map.entry("三暗刻", 16),
                    // 12番
                    Map.entry("全不靠", 12), Map.entry("组合龙", 12), Map.entry("大于五", 12),
                    Map.entry("小于五", 12), Map.entry("三风刻", 12),
                    // 8番
                    Map.entry("花龙", 8), Map.entry("推不倒", 8), Map.entry("三色三同顺", 8),
                    Map.entry("三色三节高", 8), Map.entry("无番和", 8), Map.entry("妙手回春", 8),
                    Map.entry("海底捞月", 8), Map.entry("杠上开花", 8), Map.entry("抢杠和", 8),
                    // 6番
                    Map.entry("碰碰和", 6), Map.entry("混一色", 6), Map.entry("三色三步高", 6),
                    Map.entry("五门齐", 6), Map.entry("全求人", 6), Map.entry("双暗杠", 6),
                    Map.entry("双箭刻", 6),
                    // 4番
                    Map.entry("全带幺", 4), Map.entry("不求人", 4), Map.entry("双明杠", 4),
                    Map.entry("和绝张", 4),
                    // 2番
                    Map.entry("箭刻", 2), Map.entry("圈风刻", 2), Map.entry("门风刻", 2),
                    Map.entry("门前清", 2), Map.entry("平和", 2), Map.entry("四归一", 2),
                    Map.entry("双同刻", 2), Map.entry("双暗刻", 2), Map.entry("暗杠", 2),
                    Map.entry("断幺", 2),
                    // 1番
                    Map.entry("一般高", 1), Map.entry("喜相逢", 1), Map.entry("连六", 1),
                    Map.entry("老少副", 1), Map.entry("幺九刻", 1), Map.entry("明杠", 1),
                    Map.entry("缺一门", 1), Map.entry("无字", 1), Map.entry("边张", 1),
                    Map.entry("嵌张", 1), Map.entry("单钓将", 1), Map.entry("自摸", 1),
                    Map.entry("花牌", 1), Map.entry("明暗杠", 5));

    static final Map<String, Integer> RIICHI_HAN =
            Map.ofEntries(
                    // 1番
                    Map.entry("立直", 1), Map.entry("一发", 1), Map.entry("门前清自摸和", 1),
                    Map.entry("断幺九", 1), Map.entry("平和", 1), Map.entry("一杯口", 1),
                    Map.entry("役牌", 1), Map.entry("场风", 1), Map.entry("自风", 1),
                    Map.entry("役牌·白", 1), Map.entry("役牌·发", 1), Map.entry("役牌·中", 1),
                    Map.entry("自风·东", 1), Map.entry("自风·南", 1), Map.entry("自风·西", 1), Map.entry("自风·北", 1),
                    Map.entry("场风·东", 1), Map.entry("场风·南", 1), Map.entry("场风·西", 1), Map.entry("场风·北", 1),
                    Map.entry("白", 1), Map.entry("发", 1), Map.entry("中", 1),
                    Map.entry("岭上开花", 1), Map.entry("枪杠", 1), Map.entry("抢杠", 1),
                    Map.entry("海底捞月", 1), Map.entry("海底摸月", 1), Map.entry("河底捞鱼", 1),
                    Map.entry("宝牌", 1), Map.entry("赤宝牌", 1), Map.entry("里宝牌", 1), Map.entry("拔北宝牌", 1),
                    Map.entry("燕返", 1), Map.entry("杠振", 1), Map.entry("十二落抬", 1),
                    // 2番
                    Map.entry("双立直", 2), Map.entry("两立直", 2), Map.entry("七对子", 2),
                    Map.entry("混全带幺九", 2), Map.entry("一气通贯", 2), Map.entry("三色同顺", 2),
                    Map.entry("三色同刻", 2), Map.entry("三杠子", 2), Map.entry("对对和", 2),
                    Map.entry("三暗刻", 2), Map.entry("小三元", 2), Map.entry("混老头", 2),
                    Map.entry("三连刻", 2), Map.entry("五门齐", 2), Map.entry("开立直", 2),
                    // 门清 / 食下（按完整原始 key 查番数，显示名去掉后缀，对齐 Unity RiichiFanText.cs）
                    Map.entry("一气通贯（门清）", 2), Map.entry("一气通贯（食下）", 1),
                    Map.entry("三色同顺（门清）", 2), Map.entry("三色同顺（食下）", 1),
                    Map.entry("混全带幺九（门清）", 2), Map.entry("混全带幺九（食下）", 1),
                    Map.entry("纯全带幺九（门清）", 3), Map.entry("纯全带幺九（食下）", 2),
                    Map.entry("混一色（门清）", 3), Map.entry("混一色（食下）", 2),
                    Map.entry("清一色（门清）", 6), Map.entry("清一色（食下）", 5),
                    // 3番 / 5番 / 6番
                    Map.entry("二杯口", 3), Map.entry("纯全带幺九", 3), Map.entry("混一色", 3),
                    Map.entry("一色三同顺", 3), Map.entry("双倍开立直", 3),
                    Map.entry("人和", 5),
                    Map.entry("清一色", 6),
                    // 役满（13番计）
                    Map.entry("国士无双", 13), Map.entry("四暗刻", 13), Map.entry("大三元", 13),
                    Map.entry("小四喜", 13), Map.entry("字一色", 13), Map.entry("绿一色", 13),
                    Map.entry("清老头", 13), Map.entry("九莲宝灯", 13), Map.entry("四杠子", 13),
                    Map.entry("天和", 13), Map.entry("地和", 13),
                    Map.entry("大七星", 13), Map.entry("大车轮", 13),
                    Map.entry("八连庄", 13), Map.entry("包牌", 13),
                    // 双倍役满（26番计）
                    Map.entry("大四喜", 26), Map.entry("四暗刻单骑", 26),
                    Map.entry("国士无双十三面", 26), Map.entry("纯正九莲宝灯", 26));

    static final Map<String, Integer> SICHUAN_FAN =
            Map.ofEntries(
                    Map.entry("平胡", 0), Map.entry("对对胡", 1), Map.entry("清一色", 2),
                    Map.entry("带幺九", 2), Map.entry("七对", 2), Map.entry("金钩钓", 1),
                    Map.entry("清对", 3), Map.entry("将对", 3), Map.entry("龙七对", 3),
                    Map.entry("清七对", 4), Map.entry("清金钩钓", 3), Map.entry("清带幺九", 4),
                    Map.entry("清龙七对", 5), Map.entry("十八罗汉", 5), Map.entry("清十八罗汉", 7),
                    Map.entry("天胡", 5), Map.entry("地胡", 5),
                    Map.entry("根", 1), Map.entry("杠上花", 1), Map.entry("杠上炮", 1),
                    Map.entry("抢杠胡", 1), Map.entry("海底捞月", 1), Map.entry("门清", 1),
                    Map.entry("中张", 1), Map.entry("夹心五", 1));

    private FanValueLookup() {}

    static FanEntry format(String channel, String rawName) {
        return format(channel, rawName, Function.identity());
    }

    static FanEntry format(String channel, String rawName, Function<String, String> translator) {
        if (rawName == null || rawName.isBlank()) return new FanEntry("", "");
        String trimmed = rawName.trim();
        Function<String, String> tr = translator != null ? translator : Function.identity();
        var parts = trimmed.split("\\|", 4);
        if (parts.length == 4 && (parts[0].equals("BJ") || parts[0].equals("NC"))) {
            String base = parts[0].equals("NC") && parts[3].equals("平胡") ? "平和" : parts[3];
            return new FanEntry(tr.apply(base), parts[1] + parts[2]);
        }
        if (channel.equals("qingque")) return new FanEntry(tr.apply(trimmed), cn.salasasa.platform.PlatformText.tr("salasasa.qingque.calculated"));
        if (channel.equals("classical")) return classical(trimmed, tr);
        if (channel.equals("hongzhong")) return new FanEntry(tr.apply(trimmed), switch (trimmed) {
            case "平和" -> "0番";
            case "无红中", "大对子", "一条龙", "杠上花" -> "1番";
            case "七对子", "清一色" -> "2番";
            case "龙七对" -> "3番";
            default -> "";
        });
        if (channel.equals("shanghai")) return new FanEntry(tr.apply(trimmed), switch (trimmed) {
            case "门清", "大吊车", "混一色", "碰碰和", "杠开", "抢杠" -> "1番";
            case "清一色" -> "2番";
            default -> "";
        });
        if (channel.equals("wuhan")) return new FanEntry(tr.apply(trimmed), switch (trimmed) {
            case "硬和" -> "1番";
            case "风一色" -> "金顶";
            default -> "3番 / +1番";
        });
        int mult = 1;
        String baseName = trimmed;

        // Parse explicit fan suffix like "清一色 24番"
        int spaceIdx = trimmed.lastIndexOf(' ');
        if (spaceIdx > 0) {
            String suffix = trimmed.substring(spaceIdx + 1).trim();
            if (suffix.endsWith("番") || suffix.endsWith("翻")) {
                String rawKey = normalizeName(channel, trimmed.substring(0, spaceIdx).trim());
                return new FanEntry(tr.apply(stripSuffix(rawKey)), suffix);
            }
            // Parse multiplier suffix like "四归一 ×2" / "四归一 x2" / "四归一 *2"
            if (suffix.startsWith("×") || suffix.startsWith("x") || suffix.startsWith("X") || suffix.startsWith("*")) {
                try {
                    mult = Math.max(1, Integer.parseInt(suffix.substring(1).trim()));
                    baseName = trimmed.substring(0, spaceIdx).trim();
                } catch (NumberFormatException ignored) {}
            }
        }
        // Also parse attached multiplier like "四归一*2" or "四归一×2"
        if (mult == 1) {
            int sep = Math.max(baseName.lastIndexOf('*'), baseName.lastIndexOf('×'));
            if (sep > 0 && sep + 1 < baseName.length()) {
                try {
                    mult = Math.max(1, Integer.parseInt(baseName.substring(sep + 1).trim()));
                    baseName = baseName.substring(0, sep).trim();
                } catch (NumberFormatException ignored) {}
            }
        }

        // Look up value using the FULL raw key (including （门清）/（食下）),
        // then strip the suffix before translating for display (matching Unity RiichiFanText.cs).
        String lookupKey = normalizeName(channel, baseName);
        String displayBase = stripSuffix(lookupKey);
        String localizedBase = tr.apply(displayBase);
        String displayName = mult > 1 ? localizedBase + "*" + mult : localizedBase;
        if ("riichi".equals(channel) && "流局满贯".equals(lookupKey)) {
            return new FanEntry(displayName, "满贯");
        }
        Integer unitVal = lookup(channel, lookupKey);
        if (unitVal == null) return new FanEntry(displayName, "");
        int total = unitVal * mult;
        if ("riichi".equals(channel) && total >= 13) {
            return new FanEntry(displayName, total >= 26 ? "双倍役满" : "役满");
        }
        return new FanEntry(displayName, total + "番");
    }

    static FanEntry classicalFu(String label) {
        String[] parts = label.split("\\*", 2);
        int multiplier = 1;
        if (parts.length == 2) {
            try {
                multiplier = Integer.parseInt(parts[1].strip());
            } catch (NumberFormatException ignored) {
                return new FanEntry(label, "");
            }
        }
        String base = parts[0];
        int unit = switch (base) {
            case "和牌" -> 10;
            case "自摸", "边嵌吊", "刻子", "番牌对" -> 2;
            case "暗刻", "幺九刻" -> 4;
            case "明杠", "幺九暗刻", "番牌刻" -> 8;
            case "暗杠", "幺九明杠", "番牌暗刻" -> 16;
            case "幺九暗杠", "番牌明杠" -> 32;
            case "番牌暗杠" -> 64;
            default -> 0;
        };
        String title = base.equals("刻子") ? "数牌刻" + (multiplier > 1 ? "*" + multiplier : "") : label;
        return new FanEntry(title, unit == 0 ? "" : cn.salasasa.platform.PlatformText.tr("salasasa.regional.fu", unit * multiplier));
    }

    private static FanEntry classical(String name, Function<String, String> tr) {
        String value = switch (name) {
            case "混一色", "鸾凤和鸣", "岭上开花", "海底捞月", "金鸡夺食" -> "1翻";
            case "小三元" -> "2翻";
            case "清一色", "字一色" -> "3翻";
            case "大三元", "大四喜", "小四喜", "天和", "地和", "九莲宝灯", "国士无双" -> "满贯";
            default -> "";
        };
        return new FanEntry(tr.apply(name), value);
    }

    /** Strip server-side concealed/open suffix used only for han lookup (mirrors Unity RiichiFanText.YakuName). */
    static String stripSuffix(String name) {
        if (name.endsWith(SUFFIX_MENQING)) return name.substring(0, name.length() - SUFFIX_MENQING.length());
        if (name.endsWith(SUFFIX_SHIXIA)) return name.substring(0, name.length() - SUFFIX_SHIXIA.length());
        return name;
    }

    private static String normalizeName(String channel, String name) {
        if (!"sichuan".equals(channel) && "平胡".equals(name)) return "平和";
        return name;
    }

    private static Integer lookup(String channel, String name) {
        if ("riichi".equals(channel)) {
            Integer v = RIICHI_HAN.get(name);
            return v != null ? v : GUOBIAO_FAN.get(name);
        }
        if ("sichuan".equals(channel)) {
            return SICHUAN_FAN.get(name);
        }
        Integer v = GUOBIAO_FAN.get(name);
        return v != null ? v : RIICHI_HAN.get(name);
    }
}
