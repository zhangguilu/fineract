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

import com.querydsl.core.Tuple;
import com.querydsl.sql.SQLQueryFactory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.apache.fineract.infrastructure.campaigns.sms.data.SmsBusinessRulesData;
import org.apache.fineract.query.QStretchyParameter;
import org.apache.fineract.query.QStretchyReport;
import org.apache.fineract.query.QStretchyReportParameter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SmsCampaignBusinessRuleReadService {

    private final SQLQueryFactory sqlQueryFactory;

    @Transactional(readOnly = true)
    public List<SmsBusinessRulesData> retrieveBusinessRules(final String reportType) {
        final QStretchyReport report = new QStretchyReport("sr");
        final QStretchyReportParameter reportParameter = new QStretchyReportParameter("srp");
        final QStretchyParameter parameter = new QStretchyParameter("sp");
        final List<Tuple> rows = this.sqlQueryFactory
                .select(report.id, report.reportName, report.reportType, report.reportSubtype, report.description, parameter.parameterLabel,
                        parameter.parameterName)
                .from(report).leftJoin(reportParameter).on(reportParameter.reportId.eq(report.id)).leftJoin(parameter)
                .on(parameter.id.eq(reportParameter.parameterId))
                .where(StringUtils.isNotBlank(reportType) ? report.reportType.eq(reportType) : null).fetch();

        final Map<Long, SmsBusinessRulesData> rulesById = new LinkedHashMap<>();
        for (final Tuple row : rows) {
            final long id = Objects.requireNonNull(row.get(report.id)).longValue();
            final SmsBusinessRulesData rule = rulesById.computeIfAbsent(id,
                    reportId -> SmsBusinessRulesData.instance(reportId, row.get(report.reportName), row.get(report.reportType),
                            row.get(report.reportSubtype), new HashMap<>(), row.get(report.description)));
            rule.reportParamName().put(row.get(parameter.parameterLabel), row.get(parameter.parameterName));
        }
        return new ArrayList<>(rulesById.values());
    }
}
