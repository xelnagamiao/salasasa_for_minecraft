package cn.salasasa.local.gb;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Salasasa standard MCR fan table and exclusions, in its official display order. */
final class FanCatalog {
    record Fan(
            String name,
            int value,
            boolean repeat,
            List<String> excludedOnDraw,
            List<String> excludedOnDiscard) {}

    static final Map<String, Fan> FANS = new LinkedHashMap<>();

    static {
        put(
                "dasixi",
                "大四喜",
                88,
                false,
                "pengpenghe quanfengke menfengke yaojiuke yaojiuke yaojiuke yaojiuke");
        put("dasanyuan", "大三元", 88, false, "yaojiuke yaojiuke yaojiuke");
        put("lvyise", "绿一色", 88, false, "hunyise");
        put(
                "jiulianbaodeng",
                "九莲宝灯",
                88,
                false,
                "qingyise wuzi buqiuren yaojiuke",
                "qingyise wuzi yaojiuke menqianqing");
        put("sigang", "四杠", 88, false, "pengpenghe dandiaojiang");
        put(
                "lianqidui",
                "连七对",
                88,
                false,
                "qidui qingyise wuzi buqiuren",
                "qidui qingyise wuzi menqianqing");
        put(
                "shisanyao",
                "十三幺",
                88,
                false,
                "hunyaojiu wumenqi buqiuren",
                "hunyaojiu wumenqi menqianqing");
        put(
                "qingyaojiu",
                "清幺九",
                64,
                false,
                "pengpenghe quandaiyao shuangtongke shuangtongke wuzi yaojiuke yaojiuke yaojiuke"
                        + " yaojiuke");
        put("xiaosixi", "小四喜", 64, false, "sanfengke yaojiuke yaojiuke yaojiuke");
        put("xiaosanyuan", "小三元", 64, false, "shuangjianke yaojiuke yaojiuke");
        put(
                "ziyise",
                "字一色",
                64,
                false,
                "pengpenghe quandaiyao yaojiuke yaojiuke yaojiuke yaojiuke");
        put("sianke", "四暗刻", 64, false, "pengpenghe buqiuren", "pengpenghe menqianqing");
        put("yiseshuanglonghui", "一色双龙会", 64, false, "qingyise pinghe wuzi yibangao yibangao");
        put("yisesitongshun", "一色四同顺", 48, false, "siguiyi siguiyi siguiyi siguiyi");
        put("yisesijiegao", "一色四节高", 48, false, "pengpenghe");
        put("yisesibugao", "一色四步高", 32, false, "");
        put("sangang", "三杠", 32, false, "");
        put(
                "hunyaojiu",
                "混幺九",
                32,
                false,
                "pengpenghe quandaiyao yaojiuke yaojiuke yaojiuke yaojiuke");
        put("qiduizi", "七对", 24, false, "buqiuren", "menqianqing");
        put(
                "qixingbukao",
                "七星不靠",
                24,
                false,
                "quanbukao wumenqi buqiuren",
                "quanbukao wumenqi menqianqing");
        put("quanshuangke", "全双刻", 24, false, "pengpenghe duanyao wuzi");
        put("qingyise", "清一色", 24, false, "wuzi");
        put("yisesantongshun", "一色三同顺", 24, false, "");
        put("yisesanjiegao", "一色三节高", 24, false, "");
        put("quanda", "全大", 24, false, "dayuwu wuzi");
        put("quanzhong", "全中", 24, false, "duanyao wuzi");
        put("quanxiao", "全小", 24, false, "xiaoyuwu wuzi");
        put("qinglong", "清龙", 16, false, "");
        put("sanseshuanglonghui", "三色双龙会", 16, false, "pinghe wuzi");
        put("yisesanbugao", "一色三步高", 16, false, "");
        put("quandaiwu", "全带五", 16, false, "duanyao wuzi");
        put("santongke", "三同刻", 16, false, "");
        put("sananke", "三暗刻", 16, false, "");
        put("quanbukao", "全不靠", 12, false, "buqiuren", "menqianqing");
        put("zuhelong", "组合龙", 12, false, "");
        put("dayuwu", "大于五", 12, false, "wuzi");
        put("xiaoyuwu", "小于五", 12, false, "wuzi");
        put("sanfengke", "三风刻", 12, false, "");
        put("hualong", "花龙", 8, false, "");
        put("tuibudao", "推不倒", 8, false, "queyimen");
        put("sansesantongshun", "三色三同顺", 8, false, "");
        put("sansesanjiegao", "三色三节高", 8, false, "");
        put("wufanhe", "无番和", 8, false, "");
        put("miaoshouhuichun", "妙手回春", 8, false, "zimo");
        put("haidilaoyue", "海底捞月", 8, false, "");
        put("gangshangkaihua", "杠上开花", 8, false, "zimo");
        put("qiangganghe", "抢杠和", 8, false, "hejuezhang");
        put("pengpenghe", "碰碰和", 6, false, "");
        put("hunyise", "混一色", 6, false, "");
        put("sansesanbugao", "三色三步高", 6, false, "");
        put("wumenqi", "五门齐", 6, false, "");
        put("quanqiuren", "全求人", 6, false, "dandiaojiang");
        put("shuangangang", "双暗杠", 6, false, "shuanganke");
        put("shuangjianke", "双箭刻", 6, false, "yaojiuke yaojiuke");
        put("quandaiyao", "全带幺", 4, false, "");
        put("buqiuren", "不求人", 4, false, "zimo");
        put("shuangminggang", "双明杠", 4, false, "");
        put("hejuezhang", "和绝张", 4, false, "");
        put("jianke", "箭刻", 2, false, "yaojiuke");
        put("quanfengke", "圈风刻", 2, false, "");
        put("menfengke", "门风刻", 2, false, "");
        put("menqianqing", "门前清", 2, false, "");
        put("pinghe", "平和", 2, false, "wuzi");
        put("siguiyi", "四归一", 2, true, "");
        put("shuangtongke", "双同刻", 2, true, "");
        put("shuanganke", "双暗刻", 2, false, "");
        put("angang", "暗杠", 2, false, "");
        put("duanyao", "断幺", 2, false, "wuzi");
        put("yibangao", "一般高", 1, true, "");
        put("xixiangfeng", "喜相逢", 1, true, "");
        put("lianliu", "连六", 1, true, "");
        put("laoshaofu", "老少副", 1, false, "");
        put("yaojiuke", "幺九刻", 1, true, "");
        put("minggang", "明杠", 1, false, "");
        put("queyimen", "缺一门", 1, false, "");
        put("wuzi", "无字", 1, false, "");
        put("bianzhang", "边张", 1, false, "");
        put("qianzhang", "嵌张", 1, false, "");
        put("dandiaojiang", "单钓将", 1, false, "");
        put("zimo", "自摸", 1, false, "");
        put("huapai", "花牌", 1, true, "");
        put("tianhe", "天和", 8, false, "");
        put("dihe", "地和", 8, false, "");
        put("renhe", "人和", 8, false, "");
        put("mingangang", "明暗杠", 5, false, "");
    }

    private static void put(
            String key, String name, int value, boolean repeat, String... excluded) {
        List<String> draw = keys(excluded[0]);
        List<String> discard = excluded.length == 1 ? draw : keys(excluded[1]);
        FANS.put(key, new Fan(name, value, repeat, draw, discard));
    }

    private static List<String> keys(String raw) {
        return raw.isEmpty() ? List.of() : List.of(raw.split(" "));
    }
}
