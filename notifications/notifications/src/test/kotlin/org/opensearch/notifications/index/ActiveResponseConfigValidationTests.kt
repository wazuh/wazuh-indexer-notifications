/*
 * Copyright (C) 2026, Wazuh Inc.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package org.opensearch.notifications.index

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.opensearch.commons.authuser.User
import org.opensearch.commons.notifications.action.CreateNotificationConfigRequest
import org.opensearch.commons.notifications.action.UpdateNotificationConfigRequest
import org.opensearch.commons.notifications.model.ActiveResponse
import org.opensearch.commons.notifications.model.ConfigType
import org.opensearch.commons.notifications.model.NotificationConfig
import org.opensearch.notifications.model.DocInfo
import org.opensearch.notifications.model.DocMetadata
import org.opensearch.notifications.model.NotificationConfigDoc
import org.opensearch.notifications.model.NotificationConfigDocInfo
import org.opensearch.notifications.security.UserAccess
import java.time.Instant
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The manager discards an active response with a negative `stateful_timeout`, and hands a
 * `defined-agent` response only to the agent whose id is spelled the way the manager lists agents:
 * zero-padded to three digits, starting at `001`. These tests pin that create and update refuse a
 * channel the manager cannot act on, and keep accepting the ones it can.
 */
internal class ActiveResponseConfigValidationTests {

    private val configId = "active-response-channel"

    private lateinit var operations: ConfigOperations

    @BeforeEach
    fun setUp() {
        operations = mockk()
        val userAccess = mockk<UserAccess>()
        every { userAccess.validateUser(any()) } returns Unit
        every { userAccess.doesUserHaveAccess(any(), any()) } returns true
        coEvery { operations.getNotificationConfig(configId) } returns storedChannel()
        coEvery { operations.updateNotificationConfig(configId, any()) } returns true

        ConfigIndexingActions.initialize(operations, userAccess)
    }

    @Test
    fun `negative stateful_timeout on a stateless channel is refused on create and update`() {
        val activeResponse = ActiveResponse(
            type = "stateless",
            statefulTimeout = -5,
            executable = "block-ip",
            location = "all"
        )

        assertRefused(activeResponse, "stateful_timeout must not be negative")
    }

    @Test
    fun `defined-agent id not spelled as the manager lists the agent is refused and the id to use is named`() {
        assertRefused(definedAgent("0512"), "use [512]")
        assertRefused(definedAgent("1"), "use [001]")
        assertRefused(definedAgent("01000"), "use [1000]")
    }

    @Test
    fun `defined-agent id made of zeros is refused because it is not an agent`() {
        for (agentId in listOf("0", "000", "0000")) {
            assertRefused(definedAgent(agentId), "is not an agent")
        }
    }

    @Test
    fun `channels the manager can act on are stored on update`() {
        val accepted = listOf(
            definedAgent("001"),
            definedAgent("512"),
            definedAgent("1000"),
            ActiveResponse(type = "stateless", statefulTimeout = 600, executable = "block-ip", location = "all"),
            ActiveResponse(type = "stateless", statefulTimeout = 0, executable = "block-ip", location = "all"),
            ActiveResponse(type = "stateful", statefulTimeout = 600, executable = "block-ip", location = "local"),
            // agent_id is read by the manager only when location is defined-agent.
            ActiveResponse(type = "stateless", executable = "block-ip", location = "all", agentId = "0512"),
            ActiveResponse(type = "stateless", executable = "block-ip", location = "local", agentId = "1")
        )

        for (activeResponse in accepted) {
            runBlocking {
                ConfigIndexingActions.update(UpdateNotificationConfigRequest(configId, config(activeResponse)), User())
            }
            coVerify(exactly = 1) {
                operations.updateNotificationConfig(configId, match { it.config.configData == activeResponse })
            }
        }
    }

    /** Asserts that create and update both refuse [activeResponse] with [reason] and store nothing. */
    private fun assertRefused(activeResponse: ActiveResponse, reason: String) {
        val onCreate = assertFailsWith<IllegalArgumentException>("create of $activeResponse") {
            runBlocking {
                ConfigIndexingActions.create(CreateNotificationConfigRequest(config(activeResponse)), User())
            }
        }
        assertTrue(onCreate.message!!.contains(reason), "create of $activeResponse, was: ${onCreate.message}")

        val onUpdate = assertFailsWith<IllegalArgumentException>("update to $activeResponse") {
            runBlocking {
                ConfigIndexingActions.update(UpdateNotificationConfigRequest(configId, config(activeResponse)), User())
            }
        }
        assertTrue(onUpdate.message!!.contains(reason), "update to $activeResponse, was: ${onUpdate.message}")

        coVerify(exactly = 0) { operations.createNotificationConfig(any(), any()) }
        coVerify(exactly = 0) { operations.updateNotificationConfig(any(), any()) }
    }

    private fun definedAgent(agentId: String) = ActiveResponse(
        type = "stateless",
        executable = "block-ip",
        location = "defined-agent",
        agentId = agentId
    )

    private fun config(activeResponse: ActiveResponse) = NotificationConfig(
        "active response channel",
        "channel under test",
        ConfigType.ACTIVE_RESPONSE,
        activeResponse
    )

    private fun storedChannel(): NotificationConfigDocInfo {
        val stored = config(ActiveResponse(type = "stateless", executable = "block-ip", location = "all"))
        val metadata = DocMetadata(Instant.now(), Instant.now(), listOf())
        return NotificationConfigDocInfo(DocInfo(id = configId), NotificationConfigDoc(metadata, stored))
    }
}
