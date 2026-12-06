package com.xq.exam_monitor_agent;

import java.net.URI;
import java.util.Map;

/** recipeId 和 activeVersion 一起指定这个栏目绑定的配方及其发布版本。 */
public record SourceConfig(String sourceId, URI entryUrl, String recipeId, int activeVersion,
                           Map<String, String> params) {}
