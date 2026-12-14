# 后端开发

先读[仓库约定](../AGENTS.md)，从本目录运行 Maven Wrapper。`applications/` 下的 Admin 和 H5 分别打包，每个启动端显式选择业务模块、路由与权限。业务代码在 `modules/` 下按域独立维护，`shared/` 不引入业务类型。应用入口按[业务和职责分层](../docs/rule/modules.md#按业务组织)，Controller、请求 DTO、响应 DTO 和业务鉴权分别维护，路由常量放在业务根包。按[模块接入清单](../docs/rule/modules.md#模块接入清单)同步装配、配置示例和验证。

- 输入在 HTTP 边界解析，业务约束由[领域类型与用例](../docs/rule/domain.md)维护。[编码规范](../docs/rule/java-coding.md)适用于生产与测试代码。
- 新增简单业务可参考[商品 CRUD](examples/platform-product-demo/README.md)，库存竞争与幂等补偿参考[订单交易](examples/platform-transaction-demo/README.md)。正式代码不得依赖示例，示例代码、迁移和测试留在 `examples/`，默认构建不得装入示例。正式业务复用启动端显式装配的模块清单，按[数据库归属](../docs/rule/infrastructure.md#配置与迁移)管理迁移。验证单独启用、组合启用和关闭时的隔离。
- 新增接口先明确操作权限和资源范围，核对宽泛路径会否意外授权新操作。改 HTTP 行为时对照实际请求和生成的 [OpenAPI](../docs/rule/http-api.md#openapi)。写入前完成授权、输入校验与响应协商，拒绝请求验证无业务副作用。
- 改配置或依赖时验证默认关闭、按需开启、缺少必要配置和两端隔离。示例写入 [application.example.yml](config/application.example.yml)，本机配置和凭据不进构建上下文。
- 纯规则运行对应单测。事务和并发按[一致性规范](../docs/rule/consistency.md#验证)用真实数据库验证。涉及存储适配时做[隔离联调](../docs/verification.md#对象存储联调)。装配、依赖和打包变更执行[完整构建](../README.md#构建与启动)。
- 涉及示例时按需启用 `-Pproduct-demo` 或 `-Ptransaction-demo` 补验示例，并单独核对默认制品。交付前检查新旧包、配置、SQL、扫描路径和测试选择范围。删除本次产生的无效代码、过时配置、空占位与重复包装。先核实反射、框架装配、序列化和外部契约，不能只凭静态引用为零就删除。
