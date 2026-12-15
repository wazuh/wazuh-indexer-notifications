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
package org.opensearch.integtest.config

import com.google.gson.JsonObject
import org.junit.Assert
import org.opensearch.core.rest.RestStatus
import org.opensearch.integtest.PluginRestTestCase
import org.opensearch.notifications.NotificationPlugin.Companion.PLUGIN_BASE_URI
import org.opensearch.rest.RestRequest

class ActiveResponseNotificationConfigCrudIT : PluginRestTestCase() {

    fun `test negative stateful_timeout is refused on create`() {
        val response = executeRequest(
            RestRequest.Method.POST.name,
            "$PLUGIN_BASE_URI/configs",
            requestJson("""{"type":"stateless","stateful_timeout":-5,"executable":"block-ip","location":"all"}"""),
            RestStatus.BAD_REQUEST.status
        )

        assertReasonContains(response, "stateful_timeout must not be negative")
    }

    fun `test defined-agent id the manager does not list is refused on create`() {
        val nonCanonical = executeRequest(
            RestRequest.Method.POST.name,
            "$PLUGIN_BASE_URI/configs",
            requestJson(definedAgent("0512")),
            RestStatus.BAD_REQUEST.status
        )
        assertReasonContains(nonCanonical, "use [512]")

        val zero = executeRequest(
            RestRequest.Method.POST.name,
            "$PLUGIN_BASE_URI/configs",
            requestJson(definedAgent("000")),
            RestStatus.BAD_REQUEST.status
        )
        assertReasonContains(zero, "is not an agent")
    }

    fun `test canonical agent id is created and an update to an unpadded id is refused`() {
        val configId = createConfigWithRequestJsonString(requestJson(definedAgent("001")))
        Assert.assertNotNull(configId)

        val updateResponse = executeRequest(
            RestRequest.Method.PUT.name,
            "$PLUGIN_BASE_URI/configs/$configId",
            requestJson(definedAgent("1")),
            RestStatus.BAD_REQUEST.status
        )
        assertReasonContains(updateResponse, "use [001]")

        val getResponse = executeRequest(
            RestRequest.Method.GET.name,
            "$PLUGIN_BASE_URI/configs/$configId",
            "",
            RestStatus.OK.status
        )
        val stored = getResponse.get("config_list").asJsonArray.single().asJsonObject
            .get("config").asJsonObject
            .get("active_response").asJsonObject
        Assert.assertEquals("001", stored.get("agent_id").asString)
    }

    private fun definedAgent(agentId: String): String =
        """{"type":"stateless","executable":"block-ip","location":"defined-agent","agent_id":"$agentId"}"""

    private fun requestJson(activeResponse: String): String = """
        {
            "config":{
                "name":"active response channel",
                "description":"channel under test",
                "config_type":"active_response",
                "is_enabled":true,
                "active_response":$activeResponse
            }
        }
    """.trimIndent()

    private fun assertReasonContains(response: JsonObject, expected: String) {
        val reason = response.get("error").asJsonObject.get("reason").asString
        Assert.assertTrue("expected [$expected] in the reason, was: $reason", reason.contains(expected))
    }
}
