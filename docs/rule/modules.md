# 模块与目录

[后端 POM](../../backend/pom.xml) 直接聚合以下模块。子模块声明直接依赖，依赖单向、无环。`applications/`、`modules/`、`shared/` 只做目录分组，不新增父工程。

| 模块 | 职责 |
| --- | --- |
| `applications/platform-admin`、`applications/platform-h5` | 分别打包和部署，各自拥有 Controller、HTTP DTO、路由鉴权、业务装配和部署配置。 |
| `modules/platform-agent` | 正式业务 JAR，拥有用例、领域规则、Mapper 和迁移，当前由 Admin 引入。 |
| `shared/platform-common` | 需要共同维持兼容的基础契约，如 `ApiResponse`。 |
| `shared/platform-framework` | 两端复用的 Spring 技术行为，如 Web 异常映射、认证响应和追踪。 |
| `shared/platform-infrastructure` | 按需装配 MySQL、Redis 和 Elasticsearch。 |
| `shared/platform-storage` | 提供对象存储接口并隔离 S3 SDK。 |
| `examples/platform-product-demo` | 可选的端到端示例，由 `-Pproduct-demo` 加入构建。示例内按包区分 HTTP 入口和业务实现。 |
| `examples/platform-transaction-demo` | 可选的订单与库存示例，由 `-Ptransaction-demo` 加入构建。 |

示例保留 `productdemo`、`transactiondemo` 两个专用包名，正式商品、订单业务可以使用 `product`、`order`。示例的 Java 包、迁移及运行开关与正式代码隔离。正式包不得依赖示例。使用示例相同的 HTTP 路径或 Bean 名称时，不在同一进程同时启用两套实现。

提取公共代码前，明确实际调用方、规则所有者和兼容范围。`shared/` 中的模块不得依赖启动端或具体业务。

## 按业务组织

- 启动应用决定部署单元，业务模块拥有用例和数据。保留应用的 Java 根包，如 `com.example.platform.admin`，限定 Spring 扫描、OpenAPI 和安全规则。Admin 与 H5 不能互相依赖。
- 应用内先分业务，再分职责。例如 `admin.agent` 与 `admin.product` 各自维护 HTTP 入口。应用级 `config/`、`security/`、`web/` 只放跨业务共用的装配、身份校验和协议处理。
- 分类、定价等子业务开始独立演进时，先在业务内建立子业务包，再按下表分层。例如 `admin.product.pricing.controller` 对应 `admin.product.pricing.dto.request`。有实现时再建目录，避免空包和按文件数量机械拆分。
- 单元测试与被测职责同包，跨层用例测试归所属业务，跨业务的装配、模块边界和打包测试留在应用级。
- 独立部署业务时增加对应启动应用，明确唯一写入方、数据库及迁移责任、授权和兼容窗口。把原有调用改到公开契约，验证网络超时、幂等与跨进程一致性后再切换流量。不要提前创建空目录、转发层或远程调用框架。

以 [Admin 商品入口](../../backend/examples/platform-product-demo/src/main/java/com/example/platform/admin/productdemo) 为例，各职责的归属如下。

| 业务包内位置 | 职责 |
| --- | --- |
| `controller/` | 声明路由、提取身份、调用用例、处理 HTTP 响应和业务异常 |
| `dto/request/` | 描述请求字段及输入格式，将 HTTP 输入转换为用例参数 |
| `dto/response/` | 明确对外可见的字段，区分单项、分页等返回类型 |
| `security/` | 维护该业务的安全链和权限匹配规则 |
| 业务根包的 `*Routes` | 提供 Controller 和安全链共用的路径常量 |

DTO 只做数据表达和必要转换，不反向依赖 Controller、鉴权配置或业务 Service。领域规则和事务由 `modules/` 下的业务模块维护。

## 模块化与可插拔设计

应用、业务域、域内功能和具体规则都按职责与变化原因划分边界。主流程调用功能入口，各功能管理自己的规则、状态和资源生命周期。设计和评审时按场景检查以下六点。

1. **独立理解。** 从入口能看出功能的输入、结果和副作用。多个入口复用同一用例，协议、存储和供应商细节留在适配实现中。
2. **局部修改。** 规则只由一处维护。修改小功能牵涉无关代码时，先排查重复判断、共享可变状态和依赖方向。
3. **独立验证。** 纯规则用单元测试覆盖边界。需要共同保证一致性的步骤保留在[同一事务](consistency.md#写用例的事务边界)中，用集成测试验证并发和回滚。示例见[创建 Agent 的职责划分](domain.md#多入口复用)。
4. **局部替换。** 替换实现时只改对应功能和必要接入点，复验调用方依赖的共同契约。确有多种实现、外部依赖隔离或可选装配需求时再引入接口。
5. **安全停用。** 集中决定可选功能是否启用，验证开启、关闭和故障路径。关闭后不注册专属入口、服务和 Mapper，不执行专属后台任务或外部调用，其他功能保持可用。共享库按[数据库归属](infrastructure.md#配置与迁移)管理迁移。显式请求不可用能力时按契约报错。权限、幂等和数据一致性约束不可绕过。
6. **避免过度拆分。** 局部逻辑用方法，有独立语义的规则用值对象或类，多个紧密相关的组件可归入同一功能包。不要为每个小功能预建开关、空实现、独立 JAR 或插件框架。

### 域内功能拆分

先确定本次改动要改变哪个结果、谁维护这条规则、哪些副作用必须一起成功或回滚。能在现有方法中说清的步骤就地保留。遇到独立变化的规则、协议判断或资源生命周期时，提取到能独立验证的最小范围，默认限制在本包或本模块。

以创建 Agent 为例，调整 `Accept` 匹配规则时，在[响应协商](../../backend/shared/platform-framework/src/main/java/com/example/platform/framework/web/JsonResponseNegotiation.java)中修改并验证，无需触碰创建事务。调整名称规则时，从[领域对象](domain.md#多入口复用)入手，核对接口声明与存储边界。写入、回读和冲突判定共同决定一次创建结果，保留在同一事务中。

评审时检查调用方能否只通过功能入口完成操作，是否绕过规则直接读写内部状态。对真实存在且稳定的依赖边界补架构测试，例如 Agent 的 Mapper 只供本域持久化代码、用例和模块装配引用，Mapper 不反向依赖 Service。

## 代码归属与依赖

- **访问端**：在各业务包的 Controller 将 HTTP DTO 转为用例参数，从认证上下文取操作者，调用已装配业务的公开 Service。请求和响应 DTO 归访问端，响应显式选择可公开字段。
- **业务之间**：出现跨业务调用时，使用提供方的 `api/` 契约或公开事件。业务模块不得调用另一业务的内部 Service、Mapper 或直接读写其表。
- **Service**：位于 `com.example.platform.<业务名>.service`，负责资源授权、数据加载、事务及用例编排。可依赖领域类型和 Mapper，禁止依赖 Controller、HTTP DTO 或 Web 类型。任务、消息入口复用用例。查询可返回投影。
- **领域与持久化**：`domain/` 仅依赖领域类型和 Java 类型。Mapper 接口位于 `mapper/`。自定义 SQL 的 XML 与接口同名，namespace 为接口全名，语句 ID 与方法同名。通用 CRUD 可只声明接口。写入冲突由用例解释。

Service 默认使用具体类。授权、事务或依赖开始独立演进时再按职责拆分；同一事务内共同决定结果的步骤保持在一个用例中。同一职责内先平铺，用例的规则、权限或事务开始独立演进时再按用例细分。

## 按功能组织测试

- 同一组测试围绕一个可独立验收的结果。创建重放、权限拒绝、请求校验、持久化和打包启动可分别运行。按职责和环境差异决定是否拆类，避免按行数或方法数机械拆分。
- 纯规则直接测边界，HTTP 入口核对[实际响应与 OpenAPI](http-api.md#openapi)，数据库约束和并发用[真实事务](consistency.md#验证)，外部配置及进程启停用打包产物。每层验证自己能发现的问题。
- 共享必要的环境准备、请求构造和契约断言。专属数据和断言留在场景内，用例不能依赖执行顺序或另一用例写入的数据。复用 Spring 上下文时，共享资源随上下文关闭，单项测试自行释放专属资源。
- 拆分前后核对用例和关键断言。选取涉及共享资源的测试组[单独运行](../verification.md#本地与持续集成)，再核对组合运行结果，检查漏跑、重复执行和资源提前关闭。

## 共用业务模块

- Admin 和 H5 使用同一业务时，各自直接依赖该业务 JAR。业务模块维护用例、领域规则、资源授权、事务、Mapper 和迁移。两端分别维护 Controller、HTTP DTO、路由权限和部署配置。用例接收可信操作者与业务参数，返回业务结果。
- 每个新增使用端按[模块接入清单](#模块接入清单)装配业务 Bean，通过本端 YAML 启用可选业务。验证共用行为及两端各自的权限和响应契约。共享 JAR 在各自进程执行，内存状态独立。两端读写同一份数据时，明确数据源、迁移责任和部署顺序。

### 二方包发布条件

同仓库由根 Maven 工程统一构建。出现明确的跨仓库消费者，或消费方需要独立锁定和升级版本时，再评估发布到内部 Maven 仓库。

发布前确定维护者、Maven 坐标、公开调用契约、版本及兼容规则。记录配置、传递依赖和迁移要求。用实际消费者验证能从内部仓库解析发布版本并通过关键用例。

## 部署与验证

前端项目在 `frontend/` 独立构建、部署和回滚，按[前端接入约定](../../frontend/AGENTS.md)验证公开路径。后端由 `backend/` 构建，容器编排在 `deploy/`。H5 默认使用精简构建，需中间件时见[构建与启动](../../README.md#构建与启动)。两端分别从自己的运行目录加载 `config/application.yml`，通过本端业务 profile 装配接口和持久化。配置归属、同库多模块的扫描路径与版本号见[基础设施](infrastructure.md#配置与迁移)。

### 模块接入清单

1. 新增业务 JAR 时放在 `modules/`，注册到后端 POM，由实际使用端显式接入。启动端声明直接依赖，Admin 在[业务包配置](../../backend/applications/platform-admin/src/main/java/com/example/platform/admin/agent/AgentConfig.java)的 `@Import` 中登记业务入口，架构测试复用这份清单。以 Agent 为例，Admin 显式导入 [AgentModule](../../backend/modules/platform-agent/src/main/java/com/example/platform/agent/AgentModule.java)，由业务模块按 profile 注册 Service 和 Mapper。Admin 保留路由和鉴权职责。验证默认关闭和启用两种情况。
2. 提供 HTTP 接口时，在启动端分配业务路径段，Controller 与鉴权复用路由。验证本端权限及另一端路由隔离。见 [HTTP 契约](http-api.md#路由与拦截)。
3. 接入 MySQL 时，将同类业务加入使用端的公共 profile 组（Admin 为 `admin-business`），按物理库核对迁移范围，按业务核对 Mapper 注册，运行 [MySQL 集成测试](../../README.md#mysql-集成测试)。
4. 装配或打包变更在 `backend/` 运行 `clean verify`。部署参数变化时验证外部 YAML 覆盖；网关分流变化时核对完整转发路径。

[共享架构检查](../../backend/applications/src/test/java/com/example/platform/architecture/ApplicationBoundaries.java)由 [Admin](../../backend/applications/platform-admin/src/test/java/com/example/platform/admin/ModuleBoundariesTest.java) 和 [H5](../../backend/applications/platform-h5/src/test/java/com/example/platform/h5/ModuleBoundariesTest.java) 分别在本端测试类路径扫描生产包。应用显式 `@Import` 业务根包下的模块配置，检查程序按此识别模块。首次接入和迁移包时确认规则仍选中受约束的类型。

- 顶级包无环，公共代码在项目内仅依赖公共模块，Common 不引用 Spring，S3 SDK 限于存储适配包。业务模块只访问其他业务的 `api` 包，不反向依赖启动端。
- 按已有职责检查分层。纯计算模块可以没有 Mapper，声明 `@MapperScan` 的模块必须有 Mapper。检查 Mapper 的调用方及依赖方向，Controller 和 HTTP DTO 与持久化隔离，Service 与 HTTP 隔离，领域仅依赖 Java 和领域类型。
- 按注解和返回类型检查 Controller、安全配置和 DTO 的归属。[业务 JSON](http-api.md#业务-json) 必须使用 `ApiResponse<T>`，可外包 `HttpEntity` 或 `ResponseEntity`。集合、数组检查元素类型。无正文、文件和事件流按各自协议返回，有请求体时仍检查请求 DTO。
- [H5 应用测试](../../backend/applications/platform-h5/src/test/java/com/example/platform/h5/H5ApplicationTest.java)排除 Admin 类、管理端创建路由和示例迁移。H5 架构测试按 JAR 或编译目录核对正式迁移与本端已接入模块的归属。模块随包分发的迁移可以存在，运行时的迁移执行责任按物理库单独约定。针对禁用功能和跨端泄漏分别断言。

### 独立移除业务

- **停用业务时**，从 Spring 激活列表移除对应的 profile，重启后核对接口、服务和 Mapper 均未注册。若其他业务启用了共享库的 Flyway，它仍会按扫描路径校验已打包的脚本并执行待应用的迁移。
- **裁剪构建产物时**，移除业务依赖并重新构建，核对产物不再携带该模块的代码和迁移。以 Agent 为例，删除后端与 Admin POM 中的 `platform-agent` 聚合项和依赖、`modules/platform-agent/`、Admin 主代码与测试中的 `admin/agent/`、`application-agent.yml` 及 profile 组中的 `agent`。保留共用装配，公共测试不得导入业务类型。
- **沿用已有数据库时**，裁剪前先核对迁移历史，保留已执行脚本的原文件、版本和校验和。随模块移出的历史脚本可单独只读挂载并纳入该库的 Flyway 清单，验证升级和回退。移除代码不删除历史表或业务数据。参见[迁移示例](../../README.md#admin-数据库迁移)。

从模板删除商品或交易示例时，同步删除对应的示例目录、后端与 Admin POM 中的同名 profile，以及 Admin YAML 中的 profile 组条目和配置导入。两个示例都移除后无需保留空的 `examples/`。核对其他消费者和部署参数，运行[裁剪验证](../verification.md#本地与持续集成)。

## 迭代与架构演进

AI 在需求分析和评审时只选择适用的场景。先写清用户影响、必须保持的业务约束和可观测目标，再查当前数据与故障记录。缺少容量证据时先测量。交付说明列出采用的方案、验证结果、回退条件和未解决的风险，无需单独生成过程文档。

| 迭代信号 | 优先处理 | 升级条件与验收 |
| --- | --- | --- |
| 增加访问端或跨模块调用 | 复用用例，入口独立鉴权，提供方发布最小 `api/`。 | 只有真实的独立发布、隔离或伸缩需求才评估进程拆分。验证依赖方向和越权访问。 |
| 新增库存、余额、积分或状态流转 | 列出不变量、合法转换、并发竞争点、重复请求和结果未知的处理。参照[交易示例](../../backend/examples/platform-transaction-demo/README.md)。 | 按[事务验证](consistency.md#验证)覆盖最后一份额度、乱序、重复执行和写后回滚。涉及外部支付时另验回调去重、主动查询和对账。 |
| P99 上升或连接等待增加 | 分开看网关、应用、连接获取、慢 SQL、锁等待和下游。先缩短持锁时间、优化索引与批量查询。 | 数据库仍有余量才考虑扩大连接池。应用先饱和才增加副本，瓶颈在下游则限制入口或隔离高成本操作。用[相同负载复测](../verification.md#容量与恢复)。 |
| 热点读持续拖慢数据库 | 确认可容忍的陈旧时间和权威数据源，再按[缓存约定](infrastructure.md)选择缓存。 | 测失效、并发回源、缓存不可用与旧值覆盖。回退前确认数据库能承受直接读取的负载。 |
| 定时任务开始多副本运行 | 先用任务与批次唯一约束防重。长任务需要接管时再增加租约与旧执行者写入保护。 | 验证节点中断、重复调度和迟到提交。回退至单执行者时仍保留幂等记录。 |
| 外部通知不能丢、同步链路影响时延 | 明确交付时限、重复和乱序语义。需要可靠投递时按[事务约定](consistency.md#写用例的事务边界)落库并去重。 | 积压、订阅或隔离需求明确后选择 MQ。验证提交后宕机、重复投递、补发与积压恢复。切换时保留未完成事件并防止双发。 |
| 索引和查询优化后单库仍饱和 | 分清读、写、容量、热点和锁冲突。读副本需明确写后读一致性和可容忍延迟。 | 分片前先验证分片键、跨片唯一性、热点、再平衡和恢复。演练数据校验及切回，避免依赖未设计的跨库事务。 |

### 拆分服务

1. 以发布频率、资源竞争、事故影响或数据隔离要求证明拆分收益。先比较现有应用内的资源隔离、Admin 和 H5 分别扩容的成本。代码量、表数量和预估用户数不能单独决定拆分。
2. 先在现有应用内收敛调用和数据所有权，清除跨模块直连表。列出跨边界事务、鉴权、超时、追踪、重试及结果未知时的恢复路径。不能接受最终一致性的强约束优先留在同一事务边界。
3. 一次迁出一个边界。兼容旧契约后再迁移数据，校验历史及增量，灰度放量。每份数据始终明确唯一写入方。用失败率、尾延迟和业务对账决定暂停或切回。
4. 回退时先暂停受影响的写入，核对已提交记录与在途事件。确认原路径可读取新数据，再切流量。兼容窗口结束后才移除旧入口、字段或迁移工具。
