/**
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements. See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership. The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.fineract.infrastructure.campaigns.sms.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.querydsl.sql.Configuration;
import com.querydsl.sql.MySQLTemplates;
import com.querydsl.sql.PostgreSQLTemplates;
import com.querydsl.sql.SQLQueryFactory;
import com.querydsl.sql.SQLTemplates;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.fineract.infrastructure.campaigns.sms.data.SmsBusinessRulesData;
import org.apache.fineract.infrastructure.campaigns.sms.data.SmsCampaignData;
import org.apache.fineract.infrastructure.campaigns.sms.exception.SmsCampaignNotFound;
import org.apache.fineract.infrastructure.campaigns.sms.mapper.SmsCampaignMapper;
import org.apache.fineract.infrastructure.core.service.DateUtils;
import org.apache.fineract.infrastructure.core.service.PaginationHelper;
import org.apache.fineract.infrastructure.core.service.database.DatabaseSpecificSQLGenerator;
import org.apache.fineract.portfolio.calendar.service.CalendarDropdownReadPlatformService;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.jdbc.core.JdbcTemplate;

class SmsCampaignReadPlatformServiceImplTest {

    private static final String EXPECTED_SQL = """
            select sc.id, sc.campaign_name, sc.campaign_type, sc.campaign_trigger_type, sc.report_id, sc.message, \
            sc.param_value, sc.status_enum, sc.recurrence, sc.recurrence_start_date, sc.next_trigger_date, sc.last_trigger_date, \
            sc.submittedon_date, sbu.username, sc.closedon_date, clu.username, acu.username, sc.approvedon_date, \
            sr.report_name, sc.provider_id, sc.is_notification
            from sms_campaign sc
            left join m_appuser sbu
            on sbu.id = sc.submittedon_userid
            left join m_appuser acu
            on acu.id = sc.approvedon_userid
            left join m_appuser clu
            on clu.id = sc.closedon_userid
            left join stretchy_report sr
            on sr.id = sc.report_id
            where sc.id = ? and sc.is_visible = ?""";

    private final Connection connection = mock(Connection.class);
    private final PreparedStatement statement = mock(PreparedStatement.class);
    private final List<String> executedSql = new ArrayList<>();

    @Test
    void retrieveOneMapsCampaignOnPostgreSQL() throws SQLException {
        assertCampaign(PostgreSQLTemplates.builder().build());
    }

    @Test
    void retrieveOneMapsCampaignOnMySQL() throws SQLException {
        assertCampaign(MySQLTemplates.builder().build());
    }

    @Test
    void retrieveTemplateMapsBusinessRulesOnPostgreSQL() throws SQLException {
        assertTemplate(PostgreSQLTemplates.builder().build());
    }

    @Test
    void retrieveTemplateMapsBusinessRulesOnMySQL() throws SQLException {
        assertTemplate(MySQLTemplates.builder().build());
    }

    @Test
    void retrieveTemplateWithBlankReportTypeDoesNotApplyAFilter() throws SQLException {
        final SmsCampaignReadPlatformServiceImpl service = service(PostgreSQLTemplates.builder().build());

        assertTrue(service.retrieveTemplate(" ").getBusinessRulesOptions().isEmpty());
        assertEquals(1, executedSql.size());
        assertFalse(executedSql.get(0).contains("where"));
    }

    private void assertTemplate(final SQLTemplates templates) throws SQLException {
        final Object[] clientParameter = { 11, "SMS clients", "SMS", "a", "Clients", "Client", "clientId" };
        final Object[] officeParameter = { 11, "SMS clients", "SMS", "a", "Clients", "Office", "officeId" };
        final Object[] parameterless = { 12, "SMS notices", "SMS", "b", "Notices", null, null };
        final SmsCampaignReadPlatformServiceImpl service = service(templates, clientParameter, officeParameter, parameterless);

        final List<SmsBusinessRulesData> rules = List.copyOf(service.retrieveTemplate("SMS").getBusinessRulesOptions());
        assertEquals(List.of(11L, 12L), rules.stream().map(SmsBusinessRulesData::reportId).toList());
        assertEquals("SMS clients", rules.get(0).reportName());
        assertEquals("SMS", rules.get(0).reportType());
        assertEquals("a", rules.get(0).reportSubType());
        assertEquals("Clients", rules.get(0).reportDescription());
        assertEquals(Map.of("Client", "clientId", "Office", "officeId"), rules.get(0).reportParamName());
        assertEquals(1, rules.get(1).reportParamName().size());
        assertTrue(rules.get(1).reportParamName().containsKey(null));
        assertNull(rules.get(1).reportParamName().get(null));

        assertEquals(1, executedSql.size());
        final String sql = executedSql.get(0).replaceAll("\\s+", " ");
        assertFalse(sql.contains("parameter_FormatType"));
        assertTrue(sql.contains("left join stretchy_report_parameter srp on srp.report_id = sr.id"));
        assertTrue(sql.contains("left join stretchy_parameter sp on sp.id = srp.parameter_id"));
        assertTrue(sql.contains("where sr.report_type = ?"));
        verify(statement).setString(1, "SMS");
    }

    private void assertCampaign(final SQLTemplates templates) throws SQLException {
        final Timestamp nextTrigger = Timestamp.valueOf("2026-11-29 10:30:00");
        final Object[] row = { 42L, "Reminder", 1, 2, 7, "Payment due", "{}", 100, "FREQ=DAILY", nextTrigger, nextTrigger,
                Timestamp.valueOf("2026-11-28 10:30:00"), Date.valueOf("2026-11-27"), "maker", null, null, "checker",
                Date.valueOf("2026-11-28"), "SMS Report", null, null };
        final SmsCampaignReadPlatformServiceImpl service = service(templates, row);
        final ZoneId zone = ZoneId.of("Asia/Kolkata");

        try (MockedStatic<DateUtils> dateUtils = mockStatic(DateUtils.class)) {
            dateUtils.when(DateUtils::getDateTimeZoneOfTenant).thenReturn(zone);
            final SmsCampaignData data = service.retrieveOne(42L);
            assertEquals(42L, data.getId());
            assertEquals("Reminder", data.getCampaignName());
            assertEquals(7L, data.getRunReportId());
            assertEquals("SMS Report", data.getReportName());
            assertEquals("Payment due", data.getCampaignMessage());
            assertEquals(0L, data.getProviderId());
            assertFalse(data.isNotification());
            assertEquals(nextTrigger.toLocalDateTime().atZone(zone), data.getNextTriggerDate());
            assertEquals(nextTrigger.toLocalDateTime().atZone(zone), data.getRecurrenceStartDate());
            assertEquals(LocalDate.of(2026, 11, 28), data.getLastTriggerDate());
            assertEquals("maker", data.getSmsCampaignTimeLine().submittedByUsername());
            assertEquals("checker", data.getSmsCampaignTimeLine().activatedByUsername());
            assertNull(data.getSmsCampaignTimeLine().closedOnDate());
            assertNull(data.getSmsCampaignTimeLine().closedByUsername());
        }
        assertQuery(42L);
    }

    @Test
    void retrieveOneThrowsWhenNoVisibleCampaignMatches() throws SQLException {
        final SmsCampaignReadPlatformServiceImpl service = service(PostgreSQLTemplates.builder().build());
        assertThrows(SmsCampaignNotFound.class, () -> service.retrieveOne(99L));
        assertQuery(99L);
    }

    @Test
    void retrieveOneThrowsForNullId() throws SQLException {
        final SmsCampaignReadPlatformServiceImpl service = service(PostgreSQLTemplates.builder().build());
        assertThrows(SmsCampaignNotFound.class, () -> service.retrieveOne(null));
        assertEquals(0, executedSql.size());
    }

    private void assertQuery(final long campaignId) throws SQLException {
        assertEquals(1, executedSql.size());
        final String sql = executedSql.get(0).replaceAll("\\s+", " ").trim().replaceFirst(" limit (?:2|\\?)$", "");
        assertEquals(EXPECTED_SQL.replaceAll("\\s+", " "), sql);
        verify(statement).setLong(1, campaignId);
        verify(statement).setBoolean(2, true);
    }

    private SmsCampaignReadPlatformServiceImpl service(final SQLTemplates templates, final Object[]... rows) throws SQLException {
        when(connection.prepareStatement(anyString())).thenAnswer(invocation -> {
            executedSql.add(invocation.getArgument(0));
            return statement;
        });
        when(statement.executeQuery()).thenReturn(resultSet(rows));
        final SQLQueryFactory factory = new SQLQueryFactory(new Configuration(templates), () -> connection);
        return new SmsCampaignReadPlatformServiceImpl(mock(JdbcTemplate.class), mock(DatabaseSpecificSQLGenerator.class),
                mock(SmsCampaignDropdownReadPlatformService.class), mock(CalendarDropdownReadPlatformService.class),
                mock(PaginationHelper.class), new SmsCampaignBusinessRuleReadService(factory), mock(SmsCampaignMapper.class), factory);
    }

    private static ResultSet resultSet(final Object[]... rows) {
        final AtomicInteger currentRow = new AtomicInteger(-1);
        final AtomicInteger lastColumn = new AtomicInteger();
        return mock(ResultSet.class, invocation -> {
            final String method = invocation.getMethod().getName();
            if ("next".equals(method)) {
                return currentRow.incrementAndGet() < rows.length;
            }
            if ("wasNull".equals(method)) {
                return rows[currentRow.get()][lastColumn.get() - 1] == null;
            }
            if (method.startsWith("get") && invocation.getArguments().length > 0 && invocation.getArgument(0) instanceof Integer column) {
                lastColumn.set(column);
                final Object value = rows[currentRow.get()][column - 1];
                return value == null ? Mockito.RETURNS_DEFAULTS.answer(invocation) : value;
            }
            return Mockito.RETURNS_DEFAULTS.answer(invocation);
        });
    }
}
