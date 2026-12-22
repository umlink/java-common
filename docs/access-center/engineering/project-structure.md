# 工程基线与依赖

[运行职责](../02-architecture.md#apps) · [启动与迁移](development.md) · [AI 选读](../AGENTS.md)

<a id="base"></a>

## 复用基线

本分支从 Java Common 的 master 提交 `4238a1b67d49c41a2519489e7560f428106a6a86` 创建。通用规范直接读取仓库内的 [docs/rule](../../rule/modules.md)。追溯初始版本时在仓库根目录运行 `git show 4238a1b:docs/rule/modules.md`。

[选型](../01-selection.md#result)后复用现有父 POM、Wrapper、应用装配、共享组件和测试，按下表适配。AccessCenter 产物排除 Agent、商品、交易示例及其迁移和配置。

| 规划位置 | 复用与调整 |
| --- | --- |
| `backend/pom.xml` | Java 21、Spring Boot 4、Maven 多模块，沿用父工程依赖管理，具体版本以验证后的 POM 为准 |
| `backend/applications/` | 从 platform-admin 和 platform-h5 的独立启动结构提取 access-admin、access-runtime。后者显式装配认证、数据源和查询能力。每端独立配置、JAR、镜像及健康检查 |
| `backend/modules/` | 业务规则、用例、公开 API、Mapper、SQL、迁移及对应测试 |
| `backend/shared/` | 按需复用 platform-common、platform-framework 和 platform-infrastructure。platform-common 存通用契约，后两者分别提供 Web 支持与基础设施。对象存储有需求再引入 |
| `frontend/access-admin/` | React、TypeScript、Vite、pnpm、shadcn/ui、Tailwind CSS、TanStack Query、React Router。表格与表单按需选用 TanStack Table、React Hook Form、Zod |
| `contracts/` | [OpenAPI](api-conventions.md) 与资源 Schema。跨语言样例放在 `examples/`，SDK 与 CLI 按[路线图](../delivery/roadmap.md)提取 |
| `deploy/` | 复用 Compose 分端构建、端口和配置挂载。自研库只支持 [MySQL 8.4 LTS / InnoDB](../database/conventions.md)，使用 MyBatis-Plus 与 Flyway |

<a id="modules"></a>

## 业务归属与依赖

启动端持有 Controller、DTO、Spring Security 过滤链和显式模块装配。限制扫描范围，查询和写入分别导入。Runtime 仅依赖公开查询接口，按查询包限制 Mapper 扫描，不能仅靠隐藏 Controller 隔离写能力。共享基础层不依赖业务或启动端。应用互不依赖，业务模块只能通过其他模块的公开 `api` 调用，不能直接操作对方的表或 Mapper。

以下按业务能力分组。同一组先按包划分，按实际依赖提取 Maven 模块。仅启用[选型确认](../01-selection.md#result)的部分。

| 业务归属 | 提供能力及依赖 |
| --- | --- |
| 身份与用户 | 身份映射、账号状态、用户资料。租户任职信息由成员域提供 |
| 租户与组织 | 成员、邀请、访问限制、部门及任职。只引用用户标识 |
| 应用与资源 | 客户端、安装代次、准入配置、资源和操作目录 |
| 授权与决策 | 维护授权来源、转授及版本。查询用例组合各域只读结果，纯决策只接收已验证上下文、规则和判定时刻，不访问 Web、数据库、缓存或系统时钟 |
| 用户目录 | 先取决策，再批量读取用户和任职投影。判定只依赖底层资格查询，不能回调目录 |
| 配置发布 | 编排资源、授权及审计公开操作，普通同步共用提交路径。发布记录、快照与基线归此域 |
| 审计与集成 | 审计和 Outbox 接收最小记录。外部适配器经业务用例更新，不能直接写授权表 |

跨域操作由上层用例组织。例：成员停用由管理用例在同一事务内调用成员变更、授权版本更新和审计记录。成员域无需反向依赖授权域。只读组合优先批量查询，禁止用逐人调用或复制授权数据解决模块隔离。
