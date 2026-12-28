<#
.SYNOPSIS
  生成永久有效的 Android Release 签名密钥 (.jks)，并输出用于 GitHub Secrets 的 Base64 字符串。

.DESCRIPTION
  此脚本仅在本地生成密钥文件，绝不会将密钥写入 Git 仓库。
  请妥善备份生成的 .jks 文件与密码；丢失后将无法覆盖升级已安装的正式版 APK。

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\scripts\generate-keystore.ps1
  powershell -ExecutionPolicy Bypass -File .\scripts\generate-keystore.ps1 -OutPath "$HOME\keys\couple-schedule-release.jks" -Alias "couplesched"
#>
param(
  [string]$OutPath = (Join-Path $env:USERPROFILE "couple-schedule-release.jks"),
  [string]$Alias = "couplesched",
  [int]$ValidityDays = 10000
)

$ErrorActionPreference = "Stop"

if (-not (Get-Command keytool -ErrorAction SilentlyContinue)) {
  Write-Error "未找到 keytool 命令，请先安装 JDK 17+ 并确保 %JAVA_HOME%\bin 已加入 PATH。"
  exit 1
}

$resolvedOut = [System.IO.Path]::GetFullPath($OutPath)
$repoRoot = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot ".."))
if ($resolvedOut.StartsWith($repoRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
  Write-Warning "检测到输出路径位于仓库目录内！虽然 .gitignore 已忽略 *.jks，仍强烈建议将密钥存放在仓库外部目录。"
}

if (Test-Path $resolvedOut) {
  Write-Error "文件已存在: $resolvedOut 。为防止意外覆盖正式签名密钥，脚本已停止。如需重新生成请指定新的 -OutPath。"
  exit 1
}

$parentDir = Split-Path -Parent $resolvedOut
if (-not (Test-Path $parentDir)) {
  New-Item -ItemType Directory -Force -Path $parentDir | Out-Null
}

function ConvertFrom-SecureStringPlain([Security.SecureString]$sec) {
  $bstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec)
  try {
    return [System.Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr)
  } finally {
    [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
  }
}

$storePassSec = Read-Host -Prompt "请输入 Keystore 密码 (至少 6 位)" -AsSecureString
$storePassConfirmSec = Read-Host -Prompt "请再次确认 Keystore 密码" -AsSecureString
$storePass = ConvertFrom-SecureStringPlain $storePassSec
$storePassConfirm = ConvertFrom-SecureStringPlain $storePassConfirmSec

if ($storePass.Length -lt 6 -or $storePass -ne $storePassConfirm) {
  Write-Error "密码为空、长度不足 6 位或两次输入不一致。"
  exit 1
}

$keyPassSec = Read-Host -Prompt "请输入 Key 密码 (直接回车则与 Keystore 密码相同)" -AsSecureString
$keyPass = ConvertFrom-SecureStringPlain $keyPassSec
if ([string]::IsNullOrEmpty($keyPass)) {
  $keyPass = $storePass
}

Write-Host "`n正在生成 RSA-2048 密钥对 ($ValidityDays 天有效)..." -ForegroundColor Cyan

& keytool -genkeypair -v `
  -keystore $resolvedOut `
  -storetype JKS `
  -alias $Alias `
  -keyalg RSA `
  -keysize 2048 `
  -validity $ValidityDays `
  -storepass $storePass `
  -keypass $keyPass `
  -dname "CN=Couple Schedule Local, OU=Mobile, O=UniPeacher, L=Local, S=Local, C=CN"

if ($LASTEXITCODE -ne 0) {
  Write-Error "keytool 生成失败，退出码: $LASTEXITCODE"
  exit $LASTEXITCODE
}

$bytes = [System.IO.File]::ReadAllBytes($resolvedOut)
$b64 = [Convert]::ToBase64String($bytes)

Write-Host "`n============================================================" -ForegroundColor Green
Write-Host "签名密钥已生成：$resolvedOut" -ForegroundColor Green
Write-Host "请立即离线备份此 .jks 文件以及您设置的密码！" -ForegroundColor Yellow
Write-Host "============================================================`n" -ForegroundColor Green

Write-Host "请在 GitHub 仓库 Settings -> Secrets and variables -> Actions 中配置以下 4 个 Secrets：" -ForegroundColor Cyan
Write-Host "  1. ANDROID_KEYSTORE_PASSWORD = <刚才设置的 Keystore 密码>"
Write-Host "  2. ANDROID_KEY_ALIAS         = $Alias"
Write-Host "  3. ANDROID_KEY_PASSWORD      = <刚才设置的 Key 密码>"
Write-Host "  4. ANDROID_KEYSTORE_BASE64   = (下方单行 Base64 字符串，可复制到剪贴板)"

try {
  Set-Clipboard -Value $b64
  Write-Host "`n[提示] 已自动将 ANDROID_KEYSTORE_BASE64 复制到系统剪贴板！" -ForegroundColor Green
} catch {
  Write-Host "`nANDROID_KEYSTORE_BASE64:" -ForegroundColor Cyan
  Write-Output $b64
}
