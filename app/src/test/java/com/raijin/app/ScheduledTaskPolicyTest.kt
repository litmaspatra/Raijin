package com.raijin.app

import com.raijin.app.cron.ScheduledTaskStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduledTaskPolicyTest {
    @Test fun readOnlyCommandsMayRunUnattended() {
        assertTrue(ScheduledTaskStore.isReadOnly("list my reminders"))
        assertTrue(ScheduledTaskStore.isReadOnly("what is the time"))
        assertTrue(ScheduledTaskStore.isReadOnly("check battery status"))
    }

    @Test fun riskyCommandsNeedConfirmation() {
        assertFalse(ScheduledTaskStore.isReadOnly("send hi to mom on whatsapp"))
        assertFalse(ScheduledTaskStore.isReadOnly("call dad"))
        assertFalse(ScheduledTaskStore.isReadOnly("list my files and delete old ones"))
        assertFalse(ScheduledTaskStore.isReadOnly("what is the weather, search the web"))
        assertFalse(ScheduledTaskStore.isReadOnly("tell a joke to the cloud"))
        assertFalse(ScheduledTaskStore.isReadOnly("remind me to drink water"))
        assertFalse(ScheduledTaskStore.isReadOnly(""))
    }
}
