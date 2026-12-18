package com.lemonkids.parent.feature.profile

import com.lemonkids.shared.model.RewardSourcePlatforms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductShareLinkParserTest {
    @Test
    fun extractsTaobaoUrlFromMixedShareText() {
        val raw = "【淘宝】https://m.tb.cn/h.gX9abcd?tk=1234 CZ0001 「儿童益智积木礼盒」 点击链接直接打开"
        val result = parseProductShareInput(raw)
        assertTrue(result is ProductShareParseResult.Success)
        val success = result as ProductShareParseResult.Success
        assertEquals("https://m.tb.cn/h.gX9abcd?tk=1234", success.url)
        assertEquals(RewardSourcePlatforms.TAOBAO, success.platform)
    }

    @Test
    fun extractsPinduoduoUrlAndStripsTrailingChineseBracket() {
        val raw = "拼多多超值推荐，点击查看【https://mobile.yangkeduo.com/goods.html?goods_id=998877】"
        val result = parseProductShareInput(raw)
        assertTrue(result is ProductShareParseResult.Success)
        val success = result as ProductShareParseResult.Success
        assertEquals("https://mobile.yangkeduo.com/goods.html?goods_id=998877", success.url)
        assertEquals(RewardSourcePlatforms.PINDUODUO, success.platform)
    }

    @Test
    fun extractsDouyinUrlFromShareCopy() {
        val raw = "7.69 复制打开抖音，看看【积木玩具】https://v.douyin.com/iRNxyz12/ 复制此链接，打开Dou音搜索"
        val result = parseProductShareInput(raw)
        assertTrue(result is ProductShareParseResult.Success)
        val success = result as ProductShareParseResult.Success
        assertEquals("https://v.douyin.com/iRNxyz12/", success.url)
        assertEquals(RewardSourcePlatforms.DOUYIN, success.platform)
    }

    @Test
    fun recognizesTmallAndJinritemaiDomains() {
        val tmall = parseProductShareInput("https://detail.tmall.com/item.htm?id=123456") as ProductShareParseResult.Success
        val douyinShop = parseProductShareInput("https://haohuo.jinritemai.com/views/product/item2?id=123456") as ProductShareParseResult.Success
        val other = parseProductShareInput("https://example.com/product/1") as ProductShareParseResult.Success

        assertEquals(RewardSourcePlatforms.TAOBAO, tmall.platform)
        assertEquals(RewardSourcePlatforms.DOUYIN, douyinShop.platform)
        assertEquals(RewardSourcePlatforms.OTHER, other.platform)
    }

    @Test
    fun rejectsPureShareTokenWithoutHttpUrl() {
        val raw = "【淘宝】79￥ CZ0001 abCdEfGhIjK￥ 打开淘宝"
        val result = parseProductShareInput(raw)
        assertTrue(result is ProductShareParseResult.Error)
        assertTrue((result as ProductShareParseResult.Error).message.contains("复制链接"))
    }

    @Test
    fun rejectsNonHttpSchemeAndEmptyInput() {
        val blank = parseProductShareInput("   ")
        val deepLink = parseProductShareInput("taobao://item.taobao.com/item.htm?id=1")
        assertTrue(blank is ProductShareParseResult.Error)
        assertTrue(deepLink is ProductShareParseResult.Error)
        assertEquals("仅支持 http 或 https 开头的商品链接", (deepLink as ProductShareParseResult.Error).message)
    }

    @Test
    fun mapsPlatformLabels() {
        assertEquals("淘宝", platformDisplayLabel(RewardSourcePlatforms.TAOBAO))
        assertEquals("拼多多", platformDisplayLabel(RewardSourcePlatforms.PINDUODUO))
        assertEquals("抖音", platformDisplayLabel(RewardSourcePlatforms.DOUYIN))
        assertEquals("商品链接", platformDisplayLabel(RewardSourcePlatforms.OTHER))
        assertEquals("", platformDisplayLabel(null))
    }
}
