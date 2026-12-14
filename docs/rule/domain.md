# 领域模型

- 用同一业务术语命名类型、方法和测试。先明确操作、允许条件、失败和重放结果，再选择模型。
- 有稳定身份和生命周期的对象用实体；有独立语义、按值相等的量用不可变值对象。构造器或工厂保证初始状态有效。
- 聚合边界取决于一次写入必须共同维护的约束。由根对象提供变更方法；其他聚合按 ID 关联，按用例加载。
- 对象能自行判断的规则归对象。跨对象且无自然所有者的规则可用领域服务。可信操作者、资源授权、外部读取和事务编排归用例 Service。传入当前时间等外部条件，使规则可独立测试。
- 领域仅依赖 Java 与本业务领域类型。自定义 Mapper 可映射纯 Java 领域对象。MyBatis-Plus 注解归持久化类型，Wrapper 在业务模块内构建。列表和详情可用查询投影；用例限定可见记录，访问端 DTO 选择可公开字段。

## 多入口复用

同一业务判断只维护一份。HTTP、批量导入和消息入口负责协议转换，再调用同一用例。以创建 Agent 为例：

| 位置 | 决定什么 |
| --- | --- |
| Admin Controller | 绑定 `Idempotency-Key`，从认证主体取得创建者，将名称和创建键转换为值对象，并将校验失败映射到 HTTP 响应。 |
| [AgentName](../../backend/modules/platform-agent/src/main/java/com/example/platform/agent/domain/AgentName.java) | 去除首尾空白，按 Unicode 码点校验长度，排除控制字符。 |
| [CreationKey](../../backend/modules/platform-agent/src/main/java/com/example/platform/agent/domain/CreationKey.java) | 校验键的长度和字符范围，保留大小写，不裁剪空白。OpenAPI 复用其格式约束。 |
| [AgentCreationService](../../backend/modules/platform-agent/src/main/java/com/example/platform/agent/service/AgentCreationService.java) | `create(issuer, subject, CreationKey, AgentName)` 接收已校验的值对象，在同一事务内写入、回读初始名称并判断重放或冲突。 |
| 数据库 | `uk_agent_creation` 对签发方、主体和创建键保证唯一。事务与外部重试见[事务与并发](consistency.md)。 |

## 状态与验证

有实际生命周期时再定义状态。对每个转换明确源状态、允许操作、目标、重复及非法结果。用例检查权限，实体执行转换，Mapper 用旧状态或版本条件更新并检查影响行数。

纯 Java 测试覆盖允许、禁止、重复和边界输入，例如[创建键测试](../../backend/modules/platform-agent/src/test/java/com/example/platform/agent/domain/CreationKeyTest.java)。入口测试覆盖协议转换。用例测试覆盖权限与业务失败，回滚及并发冲突用真实事务验证。
