<#
.SYNOPSIS
  查询 ItsMyGo 生产 VM 的当前 IP，并可选更新 ~/.ssh/config、直接登录。

.DESCRIPTION
  走 VMware Tools 的 getGuestIPAddress（vmrun），不需要 VM 有网络、也不需要
  客户机密码。VM 换 Wi-Fi / 手机热点后 IP 变了，用这个脚本即可找回。

.EXAMPLE
  powershell -NoProfile -ExecutionPolicy Bypass -File scripts\vm-ip.ps1
  powershell -NoProfile -ExecutionPolicy Bypass -File scripts\vm-ip.ps1 -UpdateSsh
  powershell -NoProfile -ExecutionPolicy Bypass -File scripts\vm-ip.ps1 -Connect

.PARAMETER SshHost
  ~/.ssh/config 里的 Host 别名，默认 itsmygo-vm。

.PARAMETER Vmx
  虚拟机 .vmx 路径；不传则从 vmrun list / VMware 清单自动查找。

.PARAMETER UpdateSsh
  把 ~/.ssh/config 中该 Host 的 HostName 更新为查到的 IP。

.PARAMETER Connect
  更新 SSH 配置后直接 ssh 登录（隐含 UpdateSsh）。

.PARAMETER Start
  VM 未运行时先用 vmrun start 启动（nogui）。

.PARAMETER TimeoutSeconds
  等待 VMware Tools / IP 的超时秒数，默认 120。
#>
param(
    [string]$SshHost = "itsmygo-vm",
    [string]$Vmx,
    [switch]$UpdateSsh,
    [switch]$Connect,
    [switch]$Start,
    [int]$TimeoutSeconds = 120
)

$ErrorActionPreference = "Stop"

function Find-Vmrun {
    $cmd = Get-Command vmrun.exe -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $candidates = @(
        "D:\VMwareWorkstation\vmrun.exe",
        "${env:ProgramFiles(x86)}\VMware\VMware Workstation\vmrun.exe",
        "$env:ProgramFiles\VMware\VMware Workstation\vmrun.exe"
    )
    foreach ($p in $candidates) {
        if (Test-Path $p) { return $p }
    }
    throw "vmrun.exe not found. Install VMware Workstation or add vmrun to PATH."
}

function Test-VmxPath($candidate) {
    if (-not $candidate) { return $null }
    $candidate = $candidate.Trim()
    if (Test-Path -LiteralPath $candidate) { return $candidate }
    return $null
}

function Find-Vmx($vmrun) {
    # 1) 正在运行的 VM：vmrun list 第一行是计数，后面是 vmx 路径。
    #    注意：原生命令输出可能因控制台编码把中文路径解错，所以必须用 Test-Path 校验。
    $list = & $vmrun -T ws list 2>$null
    $running = @($list | Select-Object -Skip 1 | Where-Object { $_ -and $_.Trim() })
    if ($running.Count -eq 1) {
        $p = Test-VmxPath $running[0]
        if ($p) { return $p }
    }

    # 2) VMware 清单（VM 未运行时）。inventory.vmls 是 ANSI/GBK 编码，
    #    依次尝试 UTF-8 / GBK / 系统默认，取第一个能通过 Test-Path 的路径。
    $inv = Join-Path $env:APPDATA "VMware\inventory.vmls"
    if (Test-Path -LiteralPath $inv) {
        $encodings = @(
            [Text.Encoding]::UTF8,
            [Text.Encoding]::GetEncoding(936),
            [Text.Encoding]::Default
        )
        foreach ($enc in $encodings) {
            $paths = @()
            try {
                $text = [IO.File]::ReadAllText($inv, $enc)
                foreach ($m in [regex]::Matches($text, '\.config\s*=\s*"([^"]+\.vmx)"')) {
                    $p = Test-VmxPath $m.Groups[1].Value
                    if ($p) { $paths += $p }
                }
                $m = [regex]::Match($text, 'index0\.id\s*=\s*"([^"]+\.vmx)"')
                if ($m.Success) {
                    $p = Test-VmxPath $m.Groups[1].Value
                    if ($p) { $paths += $p }
                }
            } catch { }
            $paths = @($paths | Select-Object -Unique)
            if ($paths.Count -eq 1) { return $paths[0] }
            if ($paths.Count -gt 1) {
                throw "Multiple VMs found in $inv; pass -Vmx explicitly."
            }
        }
    }
    throw "VMX not found; pass -Vmx <path-to-vmx> explicitly."
}

function Get-VmIp($vmrun, $vmx, $timeout) {
    $deadline = (Get-Date).AddSeconds($timeout)
    while ((Get-Date) -lt $deadline) {
        $out = & $vmrun -T ws getGuestIPAddress $vmx 2>&1
        $text = ($out | Out-String).Trim()
        if ($text -match '^(\d{1,3}(\.\d{1,3}){3})$') { return $Matches[1] }
        Start-Sleep -Seconds 3
    }
    throw "Timed out waiting for guest IP (VMware Tools may not be running)."
}

function Update-SshHostName($sshHost, $ip) {
    $configPath = Join-Path $env:USERPROFILE ".ssh\config"
    if (-not (Test-Path $configPath)) {
        Write-Warning "SSH config not found: $configPath"
        return $false
    }
    $raw = [IO.File]::ReadAllText($configPath)
    # 注意：PowerShell 变量名不区分大小写，分隔符和替换行必须用不同名字，
    # 否则 $newline 会被 $newLine 覆盖，join 出来的配置会全部粘在一起。
    $nl = if ($raw -match "`r`n") { "`r`n" } else { "`n" }
    $lines = $raw -split "`r?`n"
    $inBlock = $false
    $hostFound = $false
    $hostNameFound = $false
    $changed = $false
    $result = New-Object System.Collections.Generic.List[string]

    foreach ($line in $lines) {
        if ($line -match '^\s*Host\s+(.+)$') {
            $names = $Matches[1].Trim() -split '\s+'
            $inBlock = $names -contains $sshHost
            if ($inBlock) { $hostFound = $true }
            $result.Add($line)
            continue
        }
        if ($inBlock -and $line -match '^\s*HostName\s+') {
            $hostNameFound = $true
            $indent = ($line -replace '^(\s*).*$', '$1')
            $replacement = "$indent" + "HostName $ip"
            $result.Add($replacement)
            if ($replacement -ne $line) { $changed = $true }
            continue
        }
        $result.Add($line)
    }

    if (-not $hostFound) {
        Write-Warning "Host '$sshHost' not found in $configPath"
        return $false
    }
    if (-not $hostNameFound) {
        Write-Warning "HostName line not found under '$sshHost'"
        return $false
    }
    if ($changed) {
        Copy-Item $configPath "$configPath.bak" -Force
        $text = $result -join $nl
        if (-not $text.EndsWith($nl)) { $text += $nl }
        [IO.File]::WriteAllText($configPath, $text, (New-Object System.Text.UTF8Encoding($false)))
    }
    return $changed
}

$vmrun = Find-Vmrun
if (-not $Vmx) { $Vmx = Find-Vmx $vmrun }
if (-not (Test-Path -LiteralPath $Vmx)) { throw "VMX not found: $Vmx" }

# 用 getGuestIPAddress 的报错判断电源状态：不比较 vmrun list 的路径字符串，
# 因为控制台编码可能把中文路径解错（本机实测会解坏 `位` 附近的字符）。
$probe = (& $vmrun -T ws getGuestIPAddress $Vmx 2>&1 | Out-String)
$poweredOn = -not ($probe -match 'not powered on')
if (-not $poweredOn) {
    if ($Start) {
        Write-Host "Starting VM ..."
        & $vmrun -T ws start $Vmx nogui | Out-Null
    } else {
        throw "VM is not running (use -Start to start it): $Vmx"
    }
}

$ip = Get-VmIp $vmrun $Vmx $TimeoutSeconds
Write-Host "VM IP: $ip"

if ($UpdateSsh -or $Connect) {
    $changed = Update-SshHostName $SshHost $ip
    if ($changed) {
        Write-Host "Updated ~/.ssh/config: $SshHost -> $ip (backup: config.bak)"
    } else {
        Write-Host "~/.ssh/config already points to $ip"
    }
}

if ($Connect) {
    Write-Host "Connecting to $SshHost ..."
    & ssh $SshHost
}
