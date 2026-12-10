package com.example.notificationhistory

import org.junit.Assert.*
import org.junit.Test

class HistoryModelsTest {
    private val sample = NotificationSnapshot("app|1", "app", "应用", "联系人", "你好", 10, 11)
    @Test fun replayKeepsIdentityAcrossReconnectTime() {
        assertEquals(sample.eventHash, sample.copy(receivedAt = 100, recovered = true).eventHash)
    }
    @Test fun sameNotificationKeyDoesNotOverwriteDifferentMessages() {
        assertNotEquals(sample.eventHash, sample.copy(body = "第二条").eventHash)
        assertNotEquals(sample.eventHash, sample.copy(postedAt = 20).eventHash)
    }
    @Test fun differentSendersAndAppsAreNotMerged() {
        assertNotEquals(sample.eventHash, sample.copy(title = "另一个联系人").eventHash)
        assertNotEquals(sample.eventHash, sample.copy(notificationKey = "other|1").eventHash)
    }
    @Test fun hashEncodingIsNotAmbiguousWhenTextContainsSeparators() {
        assertNotEquals(sample.copy(title = "a\u0000b", body = "c").eventHash,
            sample.copy(title = "a", body = "b\u0000c").eventHash)
    }
    @Test fun searchTreatsWildcardsAndSlashesLiterally() {
        assertEquals("%50\\%\\_\\\\done%", HistorySearch.pattern("  50%_\\done  "))
    }
    @Test fun ongoingContentIdentityIgnoresHeartbeatTime() {
        assertEquals(sample.contentHash, sample.copy(postedAt = 99).contentHash)
        assertNotEquals(sample.contentHash, sample.copy(body = "新内容").contentHash)
    }
}
