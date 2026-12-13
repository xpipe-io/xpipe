package io.xpipe.app.beacon.mcp;

import io.xpipe.app.process.ShellControl;
import io.xpipe.app.util.JacksonMapper;
import io.xpipe.app.util.OsType;

import io.modelcontextprotocol.spec.McpSchema;
import tools.jackson.databind.SerializationFeature;

import java.util.Map;

public final class McpResults {

    // A single result has to stay small enough for MCP clients
    public static final int MAX_LENGTH = 32 * 1024;

    public static String getFilterCommandExamples(ShellControl sc) {
        return sc.getOsType() == OsType.WINDOWS
                ? "Select-Object -First or -Last and Select-String in PowerShell, or findstr"
                : "head, tail, sed -n, or grep";
    }

    public static McpSchema.CallToolResult text(String text) {
        return McpSchema.CallToolResult.builder().addTextContent(text).build();
    }

    public static McpSchema.CallToolResult error(String text) {
        return McpSchema.CallToolResult.builder()
                .addTextContent(text)
                .isError(true)
                .build();
    }

    public static McpSchema.CallToolResult structured(Map<String, Object> map) {
        return structured(map, false);
    }

    // Clients show the text of error results instead of the structured content, where indentation only costs tokens
    public static McpSchema.CallToolResult structured(Map<String, Object> map, boolean error) {
        var json = JacksonMapper.getDefault()
                .writer()
                .without(SerializationFeature.INDENT_OUTPUT)
                .writeValueAsString(map);
        return McpSchema.CallToolResult.builder()
                .addTextContent(json)
                .structuredContent(map)
                .isError(error)
                .build();
    }
}
