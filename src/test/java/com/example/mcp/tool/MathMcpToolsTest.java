package com.example.mcp.tool;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * 验证四则运算结果和非法数字边界，不需要 Spring 容器或外部模型。
 */
class MathMcpToolsTest {
    private final MathMcpTools tools = new MathMcpTools();

    /**
     * 覆盖整数运算及负数、小数输入。
     */
    @Test
    void shouldCalculateArithmeticResults() {
        assertThat(tools.add(12, 8)).isEqualTo(20);
        assertThat(tools.subtract(12, 8)).isEqualTo(4);
        assertThat(tools.multiply(20, 3)).isEqualTo(60);
        assertThat(tools.divide(100, 4)).isEqualTo(25);
        assertThat(tools.add(-2, 0.5)).isEqualTo(-1.5);
    }

    /**
     * 正零、负零除数及溢出、非数字输入均应返回明确异常。
     */
    @Test
    void shouldRejectZeroDivisorsAndNonFiniteResults() {
        assertThatIllegalArgumentException().isThrownBy(() -> tools.divide(10, 0))
                .withMessage("除数不能为零");
        assertThatIllegalArgumentException().isThrownBy(() -> tools.divide(10, -0.0));
        assertThatIllegalArgumentException().isThrownBy(() -> tools.multiply(Double.MAX_VALUE, 2));
        assertThatIllegalArgumentException().isThrownBy(() -> tools.add(Double.NaN, 1));
    }
}
