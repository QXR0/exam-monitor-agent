package com.xq.exam_monitor_agent.agent;

import java.nio.file.Paths;

import org.springframework.stereotype.Controller;

import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;

@Controller 
public class TestAgent {
  public static HarnessAgent buildHarnessAgent() {
//       HarnessAgent agent = HarnessAgent.builder()
//                 .name("note-taker")
//                 .sysPrompt("你是一个帮助用户做笔记的助手。")
//                 // 字符串形式由 ModelRegistry 解析 —— 自动读取 DASHSCOPE_API_KEY；
//                 // 切换其他厂商时改用 "openai:gpt-5.5"、"anthropic:claude-sonnet-4-5"、
//                 // "gemini:gemini-2.0-flash" 或 "ollama:llama3"。
//                 .model("dashscope:qwen-plus")
//                 .workspace(Paths.get(".agentscope/workspace"))
//                 .compaction(CompactionConfig.builder()
//                         .triggerMessages(30)
//                         .keepMessages(10)
//                         .build())
//                 .build();
        return null;
  }
}
