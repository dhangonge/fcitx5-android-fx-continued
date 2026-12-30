/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android

import java.util.Random

/** Handwritten synthetic inputs only. A case number denotes a row in this fixed sequence. */
internal object PinyinSamples {
    const val seed = 20261230L
    val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    data class Case(val id: Int, val raw: String, val target: String, val position: Int, val neighbor: Char) {
        fun input(slip: Boolean) = if (!slip) raw else raw.replaceRange(position, position + 1, neighbor.toString())

        // Controlled pairs on opposite sides of a shared key boundary. Even a
        // correct hit has one misleading edge; all remaining keys are centred.
        fun x(index: Int, slip: Boolean): Float {
            if (index != position) return 50f
            val row = rows.single { raw[position] in it }
            val movingRight = row.indexOf(neighbor) > row.indexOf(raw[position])
            return if (movingRight != slip) 91f else 9f
        }
    }

    // Each item contributes one clean key sequence and two single-key slips at different positions.
    val cases: List<Case> by lazy {
        val random = Random(seed)
        val words = """
            nihao 你好   xiexie 谢谢   zaijian 再见   zaoshanghao 早上好
            wanan 晚安   meiguanxi 没关系   duibuqi 对不起   bukeqi 不客气
            mafan 麻烦   bangmang 帮忙   qingwen 请问   qingshaodeng 请稍等
            zhidaole 知道了   shoudao 收到   keyi 可以   mingbai 明白

            jintian 今天   mingtian 明天   zuotian 昨天   xiageyue 下个月
            zaoshang 早上   xiawu 下午   wanshang 晚上   xingqiliu 星期六
            zhoumo 周末   shijian 时间   xianzai 现在   yihuir 一会儿
            mingtianjian 明天见   dengyixia 等一下   mashangdao 马上到   chidao 迟到

            beijing 北京   shanghai 上海   guangzhou 广州   shenzhen 深圳
            hangzhou 杭州   chengdu 成都   nanjing 南京   wuhan 武汉
            ditie 地铁   huochezhan 火车站   gongjiaoche 公交车   feiji 飞机
            daohang 导航   jiudian 酒店   chepiao 车票   gaotie 高铁

            shuiguo 水果   pingguo 苹果   xiangjiao 香蕉   xihongshi 西红柿
            niunai 牛奶   kafei 咖啡   naicha 奶茶   kuangquanshui 矿泉水
            zaofan 早饭   wucan 午餐   wanfan 晚饭   waimai 外卖
            jiaozi 饺子   miantiao 面条   mifan 米饭   huoguo 火锅

            shouji 手机   diannao 电脑   jianpan 键盘   shurufa 输入法
            shuju 数据   wangluo 网络   xiaoxi 消息   zhaopian 照片
            shezhi 设置   jiantieban 剪贴板   shanchu 删除   baocun 保存
            sousuo 搜索   gengxin 更新   xiazai 下载   wenjian 文件

            gongzuo 工作   xuexi 学习   xuexiao 学校   laoshi 老师
            huiyi 会议   tongshi 同事   bangongshi 办公室   tushuguan 图书馆
            xiangmu 项目   jihua 计划   jindu 进度   baogao 报告
            wenti 问题   jiejue 解决   kaishi 开始   jieshu 结束

            tianqi 天气   xiayu 下雨   qingtian 晴天   wendu 温度
            yundong 运动   sanbu 散步   paobu 跑步   youyong 游泳
            yinyue 音乐   dianying 电影   xinwen 新闻   youxi 游戏
            pengyou 朋友   jiating 家庭   xihuan 喜欢   kuaile 快乐

            wojintianyoukong 我今天有空   womenyihuirjian 我们一会儿见
            nizaishenmedifang 你在什么地方   wozaiditiezhan 我在地铁站
            jintiantianqihenhao 今天天气很好   mingtianqubeijing 明天去北京
            woxianghekafei 我想喝咖啡   zhongwuchishenme 中午吃什么
            qingdengyixia 请等一下   womashangjiudao 我马上就到
            bangwokanyixia 帮我看一下   woyijingdaojiale 我已经到家了
            xiexienidebangzhu 谢谢你的帮助   jidedaisan 记得带伞
            jintiankaihui 今天开会   zhunishengrikuaile 祝你生日快乐
        """.trim().split(Regex("\\s+"))
        check(words.size == 256)
        words.chunked(2).flatMapIndexed { index, (code, target) ->
            check(code.all { it in 'a'..'z' } && target.all { it.code > 127 })
            val positions = code.indices.toMutableList()
            List(2) { variant ->
                val pos = positions.removeAt(random.nextInt(positions.size))
                val row = rows.single { code[pos] in it }
                val adjacent = row.indexOf(code[pos])
                val direction = when (adjacent) {
                    0 -> 1
                    row.lastIndex -> -1
                    else -> if (random.nextBoolean()) 1 else -1
                }
                Case(2 * index + variant, code, target, pos, row[adjacent + direction])
            }
        }
    }
}
