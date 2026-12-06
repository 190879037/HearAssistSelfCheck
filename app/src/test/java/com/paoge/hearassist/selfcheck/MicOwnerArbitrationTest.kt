package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.SelfCheckRepository.MicOwner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 5-B' 段2：单一麦克风原子仲裁点单测（澄清7）。
 * MicOwner 仲裁是纯 JVM 逻辑（enum + AtomicReference），可脱离 Android 环境验证：
 *  - 只有空闲（NONE）才能被抢占；
 *  - 被持有期间对方 tryAcquire 必失败（主会话运行中拒启单句 / 单句修订中拒启主会话）；
 *  - 只有持有者本人能归还（compareAndSet 防误清他人）；
 *  - 归还后立刻可被再抢占（互斥但不泄漏）。
 */
class MicOwnerArbitrationTest {

    @Test
    fun `空闲NONE可被主会话抢占`() {
        SelfCheckRepository.releaseMic(MicOwner.MAIN_SESSION)   // 复位到 NONE
        SelfCheckRepository.releaseMic(MicOwner.SINGLE_SHOT)
        assertEquals(MicOwner.NONE, SelfCheckRepository.micOwnerNow())
        assertTrue(SelfCheckRepository.tryAcquireMic(MicOwner.MAIN_SESSION))
        assertEquals(MicOwner.MAIN_SESSION, SelfCheckRepository.micOwnerNow())
        SelfCheckRepository.releaseMic(MicOwner.MAIN_SESSION)
    }

    @Test
    fun `主会话持有期间单句抢占必须失败`() {
        SelfCheckRepository.releaseMic(MicOwner.MAIN_SESSION)
        SelfCheckRepository.releaseMic(MicOwner.SINGLE_SHOT)
        assertTrue(SelfCheckRepository.tryAcquireMic(MicOwner.MAIN_SESSION))
        // 反向锁：主会话运行中，单句语音修订必须被拒
        assertFalse(SelfCheckRepository.tryAcquireMic(MicOwner.SINGLE_SHOT))
        assertEquals(MicOwner.MAIN_SESSION, SelfCheckRepository.micOwnerNow())
        SelfCheckRepository.releaseMic(MicOwner.MAIN_SESSION)
    }

    @Test
    fun `单句持有期间主会话启动必须失败`() {
        SelfCheckRepository.releaseMic(MicOwner.MAIN_SESSION)
        SelfCheckRepository.releaseMic(MicOwner.SINGLE_SHOT)
        assertTrue(SelfCheckRepository.tryAcquireMic(MicOwner.SINGLE_SHOT))
        assertFalse(SelfCheckRepository.tryAcquireMic(MicOwner.MAIN_SESSION))
        SelfCheckRepository.releaseMic(MicOwner.SINGLE_SHOT)
    }

    @Test
    fun `非持有者不能归还他人所有权`() {
        SelfCheckRepository.releaseMic(MicOwner.MAIN_SESSION)
        SelfCheckRepository.releaseMic(MicOwner.SINGLE_SHOT)
        assertTrue(SelfCheckRepository.tryAcquireMic(MicOwner.MAIN_SESSION))
        // SINGLE_SHOT 试图归还 MAIN_SESSION 持有的锁：compareAndSet 不匹配，所有权不变
        SelfCheckRepository.releaseMic(MicOwner.SINGLE_SHOT)
        assertEquals(MicOwner.MAIN_SESSION, SelfCheckRepository.micOwnerNow())
        SelfCheckRepository.releaseMic(MicOwner.MAIN_SESSION)
        assertEquals(MicOwner.NONE, SelfCheckRepository.micOwnerNow())
    }

    @Test
    fun `归还后可立即被再抢占（互斥不泄漏）`() {
        SelfCheckRepository.releaseMic(MicOwner.MAIN_SESSION)
        SelfCheckRepository.releaseMic(MicOwner.SINGLE_SHOT)
        repeat(3) {
            assertTrue(SelfCheckRepository.tryAcquireMic(MicOwner.SINGLE_SHOT))
            assertEquals(MicOwner.SINGLE_SHOT, SelfCheckRepository.micOwnerNow())
            SelfCheckRepository.releaseMic(MicOwner.SINGLE_SHOT)
            assertEquals(MicOwner.NONE, SelfCheckRepository.micOwnerNow())
        }
    }
}
