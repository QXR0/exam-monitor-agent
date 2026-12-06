package com.xq.exam_monitor_agent;

import java.util.List;
import java.util.OptionalDouble;

/** 行号从 1 开始，按 itemSelector 在原始 HTML 中的匹配顺序编号。 */
public record ParseResult(List<Notice> notices, int matchedCount, int emptyTitleCount,
                          int invalidLinkCount, List<Duplicate> duplicates, List<DateIssue> dateIssues) {
    public record Duplicate(String detailUrl, int firstRow, int repeatedRow) {}
    public record DateIssue(int row, String rawDate) {}

    public ParseResult {
        notices = List.copyOf(notices);
        duplicates = List.copyOf(duplicates);
        dateIssues = List.copyOf(dateIssues);
    }

    /** 可提取标题和链接的行数，含重复行。 */
    public int validCount() {
        return notices.size();
    }

    public int duplicateCount() {
        return duplicates.size();
    }

    public OptionalDouble emptyTitleRate() {
        return matchedCount == 0 ? OptionalDouble.empty() : OptionalDouble.of((double) emptyTitleCount / matchedCount);
    }
}
