package com.xq.exam_monitor_agent.common;

import java.net.URI;
import java.util.List;
import java.util.OptionalDouble;

/** 一个栏目在一份响应中的解析结果。行号从 1 开始，按栏目内的网页列表顺序编号。 */
public record NoticeResult(String module, URI sourceUrl, List<Notice> notices, int matchedCount, int emptyTitleCount,
                          int invalidLinkCount, List<Duplicate> duplicates, List<DateIssue> dateIssues, List<Click> clicks) {
    public record Duplicate(String detailUrl, int firstRow, int repeatedRow) {}
    /** onclick 保留该行实际的函数与参数；失败时 detailUrl 为空并说明原因。 */
    public record Click(int row, String title, String onclick, String detailUrl, String issue) {}
    public record DateIssue(int row, String rawDate) {}

    /** 输入旧版直接链接配方的结果字段，创建没有点击记录的栏目结果。 */
    public NoticeResult(String module, URI sourceUrl, List<Notice> notices, int matchedCount, int emptyTitleCount,
                        int invalidLinkCount, List<Duplicate> duplicates, List<DateIssue> dateIssues) {
        this(module, sourceUrl, notices, matchedCount, emptyTitleCount, invalidLinkCount, duplicates, dateIssues, List.of());
    }

    /** 输入公告及诊断列表，复制后保存，避免后续采集修改已返回的结果。 */
    public NoticeResult {
        notices = List.copyOf(notices);
        duplicates = List.copyOf(duplicates);
        dateIssues = List.copyOf(dateIssues);
        clicks = clicks == null ? List.of() : List.copyOf(clicks);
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
