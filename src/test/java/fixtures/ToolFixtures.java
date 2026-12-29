package fixtures;

import com.example.mcp.annotation.McpServerGroup;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

/**
 * 注册测试专用的工具类。放在应用扫描路径外，避免异常分组影响其他测试。
 */
public final class ToolFixtures {
    private ToolFixtures() {
    }

    /** 模拟通过构造器注入的业务依赖。 */
    public static class Prefix {
        String value() {
            return "injected-";
        }
    }

    /** 通过接口暴露工具方法，用于验证 JDK 动态代理。 */
    public interface Query {
        /**
         * 使用指定的键进行查询。
         *
         * @param key 查询键
         * @return 用于区分目标对象和代理调用的结果
         */
        String query(String key);
    }

    /** 同时依赖构造器注入和代理拦截的查询工具。 */
    @McpServerGroup("extra")
    public static class QueryTools implements Query {
        private final Prefix prefix;

        public QueryTools(Prefix prefix) {
            this.prefix = prefix;
        }

        @Override
        @Tool(name = "query", description = "query")
        public String query(@ToolParam(description = "key") String key) {
            return prefix.value() + key;
        }
    }

    /** 第二个同组工具，验证分组时不会覆盖已有 Bean。 */
    @McpServerGroup("extra")
    public static class OtherTools {
        @Tool(name = "other", description = "other")
        public String other() {
            return "other";
        }
    }

    /** 故意给两个不同方法配置相同的工具名称。 */
    @McpServerGroup("math")
    public static class DuplicateTools {
        @Tool(name = "duplicate", description = "first")
        public String first() {
            return "a";
        }

        @Tool(name = "duplicate", description = "second")
        public String second() {
            return "b";
        }
    }

    /** 模拟同一服务的另一个类重复提供加法工具。 */
    @McpServerGroup("math")
    public static class SameGroup {
        @Tool(name = "add", description = "collision")
        public String example() {
            return "a";
        }
    }

    /** 模拟不同服务在模型侧的工具名冲突。 */
    @McpServerGroup("text")
    public static class OtherGroup {
        @Tool(name = "add", description = "collision")
        public String example() {
            return "a";
        }
    }

    @McpServerGroup("math")
    public static class EmptyTools {
    }

    @McpServerGroup("   ")
    public static class BlankId {
    }

    @McpServerGroup("missing")
    public static class UnknownId {
    }
}
