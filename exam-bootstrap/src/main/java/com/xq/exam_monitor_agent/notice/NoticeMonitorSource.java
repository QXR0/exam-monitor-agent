package com.xq.exam_monitor_agent.notice;

import java.util.List;

/** 一个采集入口的配置：稳定的网站标识、完整入口 URL 和已经确认的配方文件路径。 */
public record NoticeMonitorSource(String website, String url, List<String> recipeFiles) {}
