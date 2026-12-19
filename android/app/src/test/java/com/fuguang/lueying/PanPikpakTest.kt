package com.fuguang.lueying

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** PikPak：分享链接要认得出来（带子目录、带密码、.net 都算），签名要和官网前端算的一样，不然接口一律不放行。 */
class PanPikpakTest {
    @Test fun shareLinkIsRecognised() {
        val a = Pan.link("原片都在这 https://mypikpak.com/s/VNab-c_1/VNsub2?act=play 提取码：x7k2")!!
        assertEquals(Disk.PIKPAK, a.disk); assertEquals("VNab-c_1", a.id); assertEquals("x7k2", a.code)
        assertEquals(Disk.PIKPAK, Pan.link("https://mypikpak.net/s/VNabc")!!.disk)
        assertNull(Pan.link("https://mypikpak.com/drive/login"))
    }

    @Test fun signMatchesWebsite() =
        assertEquals("1.81abef7a2a707b5e3bcb06b976d800c3", pikSign("0123456789abcdef0123456789abcdef", "1700000000000"))
}
