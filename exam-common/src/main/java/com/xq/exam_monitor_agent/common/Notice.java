package com.xq.exam_monitor_agent.common;

import java.beans.Transient;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/** date 保留试采时看到的日期。publishedAt 仅供落库，工具返回 JSON 时省略该字段。 */
public record Notice(String title, String link, String date, @Transient String publishedAt) {
    /** 输入标题、详情链接和提取的日期，创建公告，并把能确认的年月日留给数据库。 */
    public Notice(String title, String link, String date) {
        this(title, link, date, ParsePublishedDate(date));
    }

    /** 输入采集结果中的日期，返回标准年月日。空值或无法解析的文字返回 null。 */
    private static String ParsePublishedDate(String date) {
        if (date == null || date.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(date).toString();
        } catch (DateTimeParseException invalidDate) {
            return null;
        }
    }
}
