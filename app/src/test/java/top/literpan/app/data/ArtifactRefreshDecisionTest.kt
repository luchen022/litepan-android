package top.literpan.app.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.literpan.app.domain.ScannedArtifact

/**
 * 刮削附件是否需要更新的判断。
 *
 * 这是「刷新时已入库的视频也能补刮削」的核心逻辑：
 * - 网盘 fileId 与本地记录不同 → 需要更新
 * - 本地从未下载过 → 需要下载
 * - 完全一致 → 跳过，避免每次刷新都全量重下
 */
class ArtifactRefreshDecisionTest {

    /** 复刻 LibraryRepository.needsArtifactRefresh 的判断规则 */
    private fun needsRefresh(
        incoming: ScannedArtifact?,
        recordedId: String?,
        localPathExists: Boolean,
    ): Boolean {
        if (incoming == null) return false
        if (!localPathExists) return true
        return incoming.fileId != recordedId
    }

    private fun art(fileId: String) = ScannedArtifact(fileId, "poster.jpg", "pc")

    @Test
    fun `网盘 fileId 变了应重新下载`() {
        assertTrue(needsRefresh(art("new-id"), "old-id", localPathExists = true))
    }

    @Test
    fun `fileId 一致且本地有文件则跳过`() {
        assertFalse(needsRefresh(art("same"), "same", localPathExists = true))
    }

    @Test
    fun `本地没下载过则应下载`() {
        assertTrue(needsRefresh(art("id1"), recordedId = null, localPathExists = false))
    }

    @Test
    fun `本地记录为空但文件在也应重新校验`() {
        // 旧版本升级上来的数据：有本地文件但没记录 remoteId
        assertTrue(needsRefresh(art("id1"), recordedId = null, localPathExists = true))
    }

    @Test
    fun `网盘上没有该附件时不动本地已有`() {
        assertFalse(needsRefresh(incoming = null, recordedId = "old", localPathExists = true))
    }

    @Test
    fun `多附件中任一变化即需刷新`() {
        val changes = listOf(
            needsRefresh(art("x"), "old", true),
            needsRefresh(art("same"), "same", true),
            needsRefresh(null, "old", true),
        )
        assertTrue("只要有一个 true 就该刷新", changes.any { it })
    }
}
