# 2026-12-18 工作区共享盘（SMB）

## 用户需求

将当前工作区（`D:\old_omi`）做成共享盘，其他电脑需要对当前工作区做**直接的读写修改**，不使用“下载后再上传”的模式。

## 回复摘要

- 采用 Windows 原生 SMB 文件共享，不做上传/下载中转。
- 共享名：`old_omi`；共享路径：`D:\old_omi`。
- 新建独立本地账号 `omi_share`（仅属于 Users 组，不是管理员）；密码只在对话中单独提供，不写入仓库。
- 共享权限为 Change（读取、写入、修改），NTFS 权限为 Modify；SMB 共享只授权给该账号，未启用 Guest。
- 新增入站防火墙规则 `OMI Workspace SMB (TCP 445, Private)`：仅 Private 网络、仅 LocalSubnet、TCP 445。
- `LanmanServer` 服务保持运行并设为自动启动；账号密码永不过期，密码必须是必填项。

## 访问方式（同一局域网）

- 主机名：`LAPTOP-UDIVLFPB`；当前 WLAN IPv4：`192.168.1.163`。
- 共享地址：`\\192.168.1.163\old_omi`（主机名能解析时也可用 `\\LAPTOP-UDIVLFPB\old_omi`）。
- 账号：`LAPTOP-UDIVLFPB\omi_share`。
- 密码：见本次对话（不记录在本文件内）。
- Windows 其他电脑示例（在 cmd 或 PowerShell 中执行，密码手动输入）：

  ```bat
  net use Z: \\192.168.1.163\old_omi /user:LAPTOP-UDIVLFPB\omi_share *
  ```

  映射后直接在 `Z:` 盘打开文件编辑保存，即直接修改主机上的原文件。
- macOS：Finder → 前往 → 连接服务器 → `smb://192.168.1.163/old_omi`。

## 验证结果（2026-12-18 22:17–22:19）

- TCP 445：`127.0.0.1` 和 `192.168.1.163` 均可连通。
- 使用 `omi_share` 账号，经 `\\127.0.0.1\old_omi` 和 `\\192.168.1.163\old_omi` 两次 SMB 认证均成功；新建测试文件、读取、追加保存、删除均成功。
- `Get-SmbShareAccess` 仅有一条授权：`LAPTOP-UDIVLFPB\omi_share | Allow | Change`。
- `icacls` 为该账号授予 `(OI)(CI)M`，处理 6072 个对象、0 个失败；测试文件已清理，无残留。
- 账号状态：`Enabled=True`、`PasswordRequired=True`、`PasswordExpires` 为空（永不过期）、仅 Users 组成员、非管理员。
- `netsh advfirewall firewall show rule` 确认规则已启用：Private、LocalSubnet、TCP 445。
- 尚未用第二台物理电脑实测；当前验证覆盖本机回环和本机 LAN IP 的 SMB 认证与读写。

## 决定与限制

- 采用 SMB 直连共享，不经网盘、不下载再上传。
- 仅限同一局域网/同一 WiFi 的主机访问，没有开放公网。若其他电脑不在同一网络，需要另行配置 VPN（如 Tailscale）或其它远程访问方式。
- 主机休眠、关机、断网或 DHCP 改变 IP 时共享不可用；IP 变化后需要更新访问地址。
- 密码不写入 discussions/，也不在仓库中保存明文凭据文件。
- 新增账号、修改密码、调整防火墙等操作仍需管理员权限。
