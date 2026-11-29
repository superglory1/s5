package com.myscreenchina.app.ocr

/**
 * Lightweight offline Forward Maximum Matching (FMM) Chinese word tokenizer.
 * Combined with multi-select chips in the UI, users can tap any segmented word
 * OR tap adjacent chips to select any custom word/phrase effortlessly.
 */
object ChineseTokenizer {

    private val commonWords: Set<String> = setOf(
        // High-frequency 4-char & 3-char expressions
        "感兴趣", "没有关系", "没关系", "不好意思", "对不起", "谢谢你", "不客气", "为什么",
        "怎么样", "什么意思", "实话实说", "事实真相", "不可思议", "顺其自然", "理所当然",
        "莫名其妙", "一模一样", "不知所措", "全心全意", "无可奈何", "不得不", "差不多",
        "来不及", "受不了", "大不了", "差不多", "一方面", "另一方面", "一般来说",
        // High-frequency 2-char drama, daily life & HSK vocabulary
        "工作", "家庭", "认可", "不会", "追随", "唯一", "应该", "事实", "真相", "城市",
        "我们", "你们", "他们", "她们", "自己", "大家", "别人", "什么", "怎么", "哪里",
        "这里", "那里", "时候", "时间", "今天", "明天", "昨天", "现在", "以前", "以后",
        "已经", "一直", "一定", "一起", "一般", "一下", "一点", "一样", "非常", "特别",
        "真的", "其实", "本来", "原来", "后来", "突然", "终于", "刚刚", "马上", "立刻",
        "可以", "可能", "能够", "必须", "需要", "愿意", "希望", "觉得", "认为", "以为",
        "知道", "明白", "了解", "认识", "记得", "忘记", "相信", "怀疑", "担心", "害怕",
        "喜欢", "讨厌", "高兴", "开心", "难过", "伤心", "生气", "着急", "紧张", "放心",
        "满意", "后悔", "抱歉", "感谢", "原谅", "理解", "支持", "反对", "同意", "拒绝",
        "接受", "放弃", "坚持", "努力", "加油", "成功", "失败", "开始", "结束", "继续",
        "停止", "改变", "决定", "选择", "准备", "计划", "安排", "解决", "处理", "办法",
        "问题", "事情", "情况", "结果", "原因", "理由", "条件", "机会", "经验", "能力",
        "关系", "影响", "意义", "价值", "重要", "主要", "简单", "复杂", "容易", "困难",
        "方便", "麻烦", "清楚", "模糊", "正确", "错误", "安全", "危险", "健康", "幸福",
        "生活", "结婚", "离婚", "爱情", "感情", "婚姻", "朋友", "同事", "老板", "客户",
        "公司", "部门", "项目", "合同", "业务", "市场", "价格", "工资", "赚钱", "花钱",
        "房子", "车子", "学校", "老师", "学生", "孩子", "儿子", "女儿", "爸爸", "妈妈",
        "父母", "老公", "老婆", "丈夫", "妻子", "先生", "太太", "小姐", "女士", "医生",
        "律师", "警察", "社会", "世界", "国家", "中国", "北京", "上海", "地方", "环境",
        "因为", "所以", "但是", "可是", "不过", "虽然", "如果", "只要", "只有", "无论",
        "不管", "而且", "并且", "或者", "还是", "甚至", "反正", "既然", "即使", "哪怕",
        "除了", "关于", "对于", "按照", "根据", "通过", "为了", "由于", "因此", "于是",
        "然后", "接着", "同时", "另外", "此外", "总之", "毕竟", "难道", "究竟", "到底",
        "根本", "完全", "彻底", "绝对", "确实", "实在", "简直", "居然", "竟然", "幸亏",
        "最好", "尽量", "千万", "一定", "肯定", "大概", "也许", "可能", "似乎", "好像",
        "说话", "聊天", "讨论", "商量", "解释", "说明", "证明", "表示", "表达", "建议",
        "提醒", "通知", "告诉", "回答", "提问", "帮助", "照顾", "保护", "陪伴", "离开",
        "回来", "回去", "出来", "出去", "进来", "进去", "起来", "下来", "过来", "过去",
        "看见", "听见", "找到", "遇到", "碰到", "拿到", "收到", "送到", "买到", "做到",
        "吃饭", "喝茶", "喝酒", "睡觉", "起床", "上班", "下班", "出差", "开会", "加班",
        "电话", "手机", "微信", "消息", "信息", "邮件", "照片", "视频", "电影", "电视",
        "新闻", "故事", "秘密", "压力", "责任", "义务", "权利", "利益", "好处", "坏处",
        "公平", "公正", "诚实", "真诚", "善良", "聪明", "勇敢", "自信", "独立", "成熟",
        "年轻", "漂亮", "帅气", "可爱", "优秀", "厉害", "普通", "正常", "奇怪", "无聊",
        "有趣", "意思", "幽默", "认真", "仔细", "粗心", "耐心", "热情", "冷淡", "客气",
        "礼貌", "尊重", "信任", "背叛", "欺骗", "隐瞒", "误会", "矛盾", "冲突", "吵架",
        "和好", "分手", "表白", "约会", "见面", "联系", "告别", "思念", "想念", "期待",
        "梦想", "理想", "目标", "方向", "未来", "过去", "目前", "暂时", "永远", "从来",
        "总是", "经常", "常常", "有时", "偶尔", "很少", "几乎", "稍微", "比较", "更加",
        "越来越", "不会", "不能", "不是", "没有", "不要", "不用", "不必", "不敢", "不想",
        "不肯", "不愿", "不错", "不好", "不对", "不行", "不够", "不同", "一样", "这么",
        "那么", "这样", "那样", "多少", "几个", "哪些", "这个", "那个", "每个", "所有",
        "全部", "部分", "其他", "别的", "任何", "一切", "大家", "人们", "女人", "男人"
    )

    private const val MAX_WORD_LEN = 4

    fun tokenize(text: String, charMode: Boolean = false): List<String> {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return emptyList()

        if (charMode) {
            return cleaned
                .filter { !it.isWhitespace() && !isPunctuation(it) }
                .map { it.toString() }
        }

        val tokens = mutableListOf<String>()
        var i = 0
        val n = cleaned.length
        while (i < n) {
            val ch = cleaned[i]
            if (ch.isWhitespace() || isPunctuation(ch)) {
                i++
                continue
            }
            if (!PinyinConverter.isChineseChar(ch)) {
                // Group consecutive Latin/digit chars
                val start = i
                while (i < n && !cleaned[i].isWhitespace() && !isPunctuation(cleaned[i]) && !PinyinConverter.isChineseChar(cleaned[i])) {
                    i++
                }
                tokens.add(cleaned.substring(start, i))
                continue
            }

            var matched: String? = null
            val maxLen = minOf(MAX_WORD_LEN, n - i)
            for (len in maxLen downTo 2) {
                val candidate = cleaned.substring(i, i + len)
                if (commonWords.contains(candidate)) {
                    matched = candidate
                    break
                }
            }
            if (matched != null) {
                tokens.add(matched)
                i += matched.length
            } else {
                tokens.add(ch.toString())
                i++
            }
        }
        return tokens
    }

    private fun isPunctuation(ch: Char): Boolean {
        return ch in "，。！？、；：“”‘’（）()《》<>【】[]—…·.,!?;:'\"-_/\\"
    }
}
