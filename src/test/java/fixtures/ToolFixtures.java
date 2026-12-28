package fixtures;

import com.example.mcp.annotation.McpServerGroup;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

// 故意放在应用扫描路径以外，单独装配异常配置和代理用例。
public class ToolFixtures {
    public static class Prefix {
        String value() { return "injected-"; }
    }

    public interface Query {
        String query(String key);
    }

    @McpServerGroup("extra")
    public static class QueryTools implements Query {
        private final Prefix prefix;

        public QueryTools(Prefix prefix) { this.prefix = prefix; }

        @Tool(name = "query", description = "query")
        public String query(@ToolParam(description = "key") String key) {
            return prefix.value() + key;
        }
    }

    @McpServerGroup("extra")
    public static class OtherTools {
        @Tool(name = "other", description = "other")
        public String other() { return "other"; }
    }

    @McpServerGroup("math")
    public static class DuplicateTools {
        @Tool(name = "duplicate", description = "first")
        public String first() { return "a"; }

        @Tool(name = "duplicate", description = "second")
        public String second() { return "b"; }
    }

    @McpServerGroup("math")
    public static class SameGroup {
        @Tool(name = "add", description = "collision")
        public String example() { return "a"; }
    }

    @McpServerGroup("text")
    public static class OtherGroup {
        @Tool(name = "add", description = "collision")
        public String example() { return "a"; }
    }

    @McpServerGroup("math")
    public static class EmptyTools { }

    @McpServerGroup("   ")
    public static class BlankId { }

    @McpServerGroup("missing")
    public static class UnknownId { }
}
