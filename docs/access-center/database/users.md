# 用户与成员表设计

[返回目录](../README.md) · [通用约束](conventions.md) · [目录接口与缓存](../integration/directory-api.md#profiles) · [验收](../delivery/acceptance.md#cases)

本篇集中维护 用户表字段与约束。每张表独立成节，按表名定位后读到下一同级标题即可。建表时机见[交付路线](../delivery/roadmap.md)，不预建未启用的附表。

| 表名 | 用途 | 启用条件 |
| --- | --- | --- |
| [users](#users) | 全局用户核心 | 核心 |
| [user_profiles](#user_profiles) | 全局个人资料 | 编辑个人资料 |
| [user_contacts](#user_contacts) | 个人联系方式 | 独立联系资料 |
| [user_identities](#user_identities) | 外部身份映射 | 核心 |
| [tenant_members](#tenant_members) | 租户成员核心 | 核心 |
| [tenant_member_profiles](#tenant_member_profiles) | 租户任职资料 | 任职管理 |
| [user_preferences](#user_preferences) | 全局偏好 | 按需 |
| [user_extensions](#user_extensions) | 全局扩展值 | 按需 |
| [tenant_member_extensions](#tenant_member_extensions) | 租户成员扩展值 | 按需 |
| [user_attribute_definitions](#user_attribute_definitions) | 自定义属性定义 | 按需 |
| [user_sensitive_info](#user_sensitive_info) | 敏感及实名信息 | 按需 |

**共同约定**　主外键和时间见[通用约定](conventions.md)。以 user_id 为主键的附表每人至多一行。成员附表用 (tenant_id, member_id) 联合引用 tenant_members(tenant_id, id)，每个成员每表至多一行。缺少附表记录不影响基础查询。

<a id="users"></a>

## users · 全局用户核心

主键 id。user_no 全局唯一且不复用。display_name 为非空默认显示名，avatar 为可空头像资源引用。status、source、deleted_at 分别记录账户状态、来源、注销时间。profile_version 为递增的基础展示资料版本。

只保存跨应用常用的展示信息。昵称变动不隐式修改 display_name，密码、联系方式、实名资料不进此表。

<a id="user_profiles"></a>

## user_profiles · 全局个人资料

主键兼外键 user_id。按需启用 nickname、gender、birthday（date）、country_code、province_code、city_code、district_code、introduction、signature、education、occupation。各字段可空，不要求注册时填写。生日和地区等仅按可见字段返回。

<a id="user_contacts"></a>

## user_contacts · 个人联系方式

主键 id，外键 user_id。type 区分 PHONE、EMAIL 等，value 存受保护的联系方式，country_code 为电话国际区号。is_primary、is_verified、verified_at、status 记录主联系方式、验证状态和有效性。

仅状态有效且 is_primary 为真的记录生成标记 1，其他为 NULL。按 (user_id, type, current_mark) 建[当前唯一键](conventions.md#current)。切换时锁用户行，先取消旧主项再设置新主项。更换号码或地址后重置验证状态。登录联系方式的验证结果来自认证服务，普通资料修改不能改变登录凭据。若完全由身份服务维护则不重复建表。

<a id="user_identities"></a>

## user_identities · 外部身份映射

主键 id，外键 user_id。provider_type、issuer、subject、status、bound_at 记录身份来源及绑定状态。(issuer, subject) 唯一，按 user_id 建反查索引。禁止仅凭邮箱、手机号或姓名自动合并账号。若上游已代理第三方身份，只映射业务实际信任的签发方。

<a id="tenant_members"></a>

## tenant_members · 租户成员核心

主键 id 即 member_id。tenant_id 引用 tenants，user_id 引用 users。(tenant_id, id) 唯一供复合外键引用。display_name、avatar 可空，空白转 NULL，回退规则见[展示资料](#read-model)。头像保存资源引用，文件服务按可见性签发短期地址，替换后清理无引用对象。member_no 为租户内成员编号。status、joined_at、expires_at（可空）、left_at 表达状态、开始、访问截止与正式离开，访客须有截止时间。member_profile_version 记录成员展示资料版本。

[成员状态](tenants.md#members)决定有效性。保留离开记录。以 left_at 生成[当前标记](conventions.md#current)，分别唯一约束 (tenant_id, user_id, current_mark) 和 (tenant_id, member_no, current_mark)。member_no 可为空，空白先转 NULL。停用不会解除唯一性。离开时终止关联授权，重新加入创建新 id，不继承旧资料或角色。按 user_id 反查所属租户。

<a id="tenant_member_profiles"></a>

## tenant_member_profiles · 租户任职资料

主键 (tenant_id, member_id)。work_email、work_phone、office_location 为工作联系资料。employee_type、employment_status、entry_date、resignation_date、job_title 描述任职信息。manager_member_id 可空，与 tenant_id 联合引用同租户成员，禁止自指和循环。

任职状态与访问状态分开。部门、岗位、用户组仍由[组织关系表](organizations.md)管理，职务名称不自动授予角色。

<a id="user_preferences"></a>

## user_preferences · 全局偏好

主键兼外键 user_id。language、timezone、theme、date_format、time_format 和 notification_settings（JSON 对象）均可选，缺省使用产品默认值。应用内的筛选条件、草稿和最近使用的租户不能作为全局会话状态写入此表。

<a id="user_extensions"></a>

## user_extensions · 全局扩展值

主键兼外键 user_id。attributes 为 JSON 对象，schema_version 标识写入时使用的全局属性定义版本。只允许 GLOBAL 属性，例如 englishName。允许租户独立维护的内容应写入成员扩展表。

<a id="tenant_member_extensions"></a>

## tenant_member_extensions · 租户成员扩展值

主键 (tenant_id, member_id)。attributes 为 JSON 对象，schema_version 对应该租户的属性定义版本。例如甲公司定义 storeCode，乙公司定义 teacherNo。读写时按当前租户解析，禁止跨租户套用定义。

<a id="user_attribute_definitions"></a>

## user_attribute_definitions · 自定义属性定义

主键 id。scope 为 GLOBAL 时 tenant_id 必须为空，由平台管理员维护。TENANT 时 tenant_id 必填并引用 tenants，由本租户获授权的管理员维护。用 CHECK 约束 scope 与 tenant_id 搭配。唯一键 (tenant_id, code) 约束租户定义，另以仅 GLOBAL 为 1、其余为 NULL 的 global_mark 生成列和 code 组成唯一键，防止同名全局定义重复。

name、data_type、required、default_value、options、validation_rules 定义名称、类型、必填、默认值、枚举及校验。searchable、editable、sensitivity_level、sort_order、status 控制检索、编辑、敏感级别、排序与启停。schema_version 标记该条定义最近变更时的作用域版本。

同作用域变更串行递增版本。写入扩展值前检查版本、字段权限和类型，拒绝未知键及覆盖内置字段。新增必填项先校验存量并补值，再启用。停用保留旧值但禁止普通读写。高频筛选、唯一约束或关联字段优先迁为正式列。自定义值不得直接用于高风险授权。

<a id="user_sensitive_info"></a>

## user_sensitive_info · 敏感及实名信息

主键兼外键 user_id。仅需认证结论时保存 verification_status、verified_at 和认证服务引用 verification_ref。确有采集需求才增加 real_name、id_type、id_number。限制存储访问，敏感值加密，按用途授权、脱敏、记录访问审计并设置保留期限。禁止进入通用资料接口、缓存和明文日志。

<a id="read-model"></a>

## 展示资料读取与变更

[租户成员核心](#tenant_members)中的显示名、头像分别覆盖[全局用户核心](#users)的对应值。

- 业务记录优先引用 member_id。按 user_id 回填时同时限定租户和有效成员。常规展示只需 tenant_members 与 users，按集合读取，详细资料按需加载。历史单据如需固定当时姓名，由业务系统保留必要快照。
- 全局展示字段变更增加 profile_version，按 user_id 通知相关副本。租户覆盖字段变更增加 member_profile_version，仅失效对应成员。合并结果依赖两份版本。部门或岗位调整同时失效含这些字段的视图。
- 资料与失效事件同事务写入。头像变化不重算角色，成员停用或离开需同步撤销访问并失效资料可见性。
