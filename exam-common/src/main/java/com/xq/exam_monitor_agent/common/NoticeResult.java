package com.xq.exam_monitor_agent.common;

import java.net.URI;
import java.util.List;
import java.util.OptionalDouble;

/** 一个栏目在一份响应中的解析结果。行号从 1 开始，按网页列表或 JSON 数组的顺序编号。 */
public record NoticeResult(String module, URI sourceUrl, List<Notice> notices, int matchedCount, int emptyTitleCount,
                          int invalidLinkCount, List<Duplicate> duplicates, List<DateIssue> dateIssues) {
    public record Duplicate(String detailUrl, int firstRow, int repeatedRow) {}
    public record DateIssue(int row, String rawDate) {}

    /** 输入公告及诊断列表，复制后保存，避免后续采集修改已返回的结果。 */
    public NoticeResult {
        notices = List.copyOf(notices);
        duplicates = List.copyOf(duplicates);
        dateIssues = List.copyOf(dateIssues);
    }

    /** 可提取标题和链接的行数，含重复行。 */
    public int validCount() {
        return notices.size();
    }

    /** 无需参数，返回同一份结果中重复的详情链接条数。 */
    public int duplicateCount() {
        return duplicates.size();
    }

    /** 无需参数，返回空标题行所占比例。没有匹配行时没有比例。 */
    public OptionalDouble emptyTitleRate() {
        return matchedCount == 0 ? OptionalDouble.empty() : OptionalDouble.of((double) emptyTitleCount / matchedCount);
    }
}
