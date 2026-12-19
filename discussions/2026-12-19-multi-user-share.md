# 2026-12-19 共享盘多用户同时登录

## 用户需求

共享盘需要支持多用户同时登录。经确认：采用**每人独立账号**，自动创建 **5 个账号**，所有账号均可读写并同时访问。

## 回复摘要

- 新建 5 个本地账号：`omi_user01`、`omi_user02`、`omi_user03`、`omi_user04`、`omi_user05`，各自独立密码；密码只在本次对话中提供，不写入仓库和本文件。
- 新建本地组 `omi_share_users`，包含以上 5 个账号。
- 共享 `old_omi` 对 `LAPTOP-UDIVLFPB\omi_share_users` 授予 Change（读写/修改）权限；NTFS 权限为 Modify `(OI)(CI)M`。
- 5 个账号均已启用，密码必填、密码永不过期，属于 Users 组且不在 Administrators 组。
- 旧共享账号 `omi_share` 暂时保留（原有直授权限未动），方便过渡；确认新账号可用后可以停用。
- 网络发生变化：当前 WLAN 为手机热点 `OnePlus Ace 6 h67r 11`，网络类别为 Public，IPv4 为 `10.204.59.212`。
- 因当前网络为 Public，将防火墙规则由仅 Private 调整为 `OMI Workspace SMB (TCP 445, LocalSubnet)`：允许 Private、Public 配置下，仅本地子网访问 TCP 445。旧规则已删除。

## 访问方式（同一局域网/热点）

- 共享地址：`\\10.204.59.212\old_omi`。
- 主机名地址（能解析时可用）：`\\LAPTOP-UDIVLFPB\old_omi`。
- 每个用户使用自己的账号和对应密码，账号格式为 `LAPTOP-UDIVLFPB\omi_user01` 至 `LAPTOP-UDIVLFPB\omi_user05`（密码见本次对话）。
- Windows 其他电脑示例（把 `omi_user01` 和 `Z:` 换成对应账号/盘符，密码在提示时输入）：

  ```bat
  net use Z: \\10.204.59.212\old_omi /user:LAPTOP-UDIVLFPB\omi_user01 *
  ```

  映射后直接在 `Z:` 盘打开文件编辑保存，即直接修改主机上的原文件。
- macOS：Finder → 前往 → 连接服务器 → `smb://10.204.59.212/old_omi`。

## 验证结果（2026-12-19 10:14–10:18）

- 5 个账号均已创建成功：`Enabled=True`、`PasswordRequired=True`、`PasswordExpires` 为空（永不过期），仅属于 Users 组和 `omi_share_users` 组，均不在 Administrators 组。
- `Get-LocalGroupMember -Group omi_share_users` 列出全部 5 个账号。
- `Get-SmbShareAccess -Name old_omi` 的授权为：
  - `LAPTOP-UDIVLFPB\omi_share | Allow | Change`（旧账号，过渡保留）
  - `LAPTOP-UDIVLFPB\omi_share_users | Allow | Change`（新用户组）
- `icacls` 为 `omi_share_users` 授予 `(OI)(CI)M`，递归处理 5719 个对象，0 个失败，退出码 0。
- 5 个账号分别通过 5 个不同 SMB 入口（`127.0.0.1`、`localhost`、`LAPTOP-UDIVLFPB`、`10.204.59.212`、`192.168.56.1`）**同时建立连接**；连接全部保持期间，每个账号各自完成新建、读取、追加修改、删除测试文件，全部成功。测试文件已清理，连接已断开。
- 当前 IP `10.204.59.212` 的 TCP 445 端口测试可达。
- `netsh advfirewall firewall show rule name="OMI Workspace SMB (TCP 445, LocalSubnet)"` 确认：Enabled=Yes、Direction=In、Profiles=Private,Public、RemoteIP=LocalSubnet、LocalPort=445、Action=Allow；旧规则 `OMI Workspace SMB (TCP 445, Private)` 已不存在。
- 说明：并发验证是在主机上通过 5 个不同入口强制 5 组不同凭据建立的 5 个并发 SMB 会话，未使用 5 台物理电脑逐一测试；非管理员查询 `Get-SmbSession` 被拒绝，因此服务端会话列表未作为验证依据。

## 决定与限制

- 每个用户使用独立账号，共享权限和 NTFS 权限通过 `omi_share_users` 组统一管理，后续增减成员可继续用该组。
- 旧账号 `omi_share` 仍可访问，属于过渡保留；确认现有电脑都改用新账号后建议停用旧账号。
- 仅限同一局域网/手机热点内访问，未开放公网；防火墙只放行本地子网的 TCP 445。
- 当前 IPv4 由 DHCP 分配，热点重启或换网络后可能变化；访问前需确认当前地址。
- 主机需保持开机、联网且不休眠。
- 5 个独立密码只在对话中提供，不写入 `discussions/` 或其它仓库文件；后续改密、停用账号、增加用户均需要管理员权限。
