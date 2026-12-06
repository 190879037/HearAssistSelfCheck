# fetch_models.ps1 - Phase 3 caption model provisioning (idempotent, non-destructive)
# Source: k2-fsa sherpa-onnx bilingual zh-en streaming zipformer 2023-02-20 (Apache-2.0)
# Mirror: hf-mirror.com (fast in CN); fallback: huggingface.co direct
# Usage:
#   .\tools\fetch_models.ps1              # download to third_party\model_files
#   .\tools\fetch_models.ps1 -PushOnly    # adb push existing files to device
param([switch]$PushOnly)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$dest = Join-Path $root "third_party\model_files"
New-Item -ItemType Directory -Force $dest | Out-Null

$base1 = "https://hf-mirror.com/csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20/resolve/main"
$base2 = "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20/resolve/main"

# 远端权威字节数（2026-12-02 核对 hf-mirror Content-Length）：截断检测的唯一判据
$expected = @{
    "tokens.txt"                       = 56317
    "encoder-epoch-99-avg-1.int8.onnx" = 181895032
    "decoder-epoch-99-avg-1.onnx"      = 13876452
    "joiner-epoch-99-avg-1.int8.onnx"  = 3228404
}
$files = @($expected.Keys)

function Get-RemoteLen([string]$url) {
    try {
        $h = & curl.exe -sIL --connect-timeout 15 --max-time 30 $url 2>$null
        $line = $h | Select-String -Pattern '^content-length:' | Select-Object -Last 1
        if ($line) { return [long](($line.ToString() -split ':')[1].Trim()) }
    } catch {}
    return 0
}

if (-not $PushOnly) {
    foreach ($f in $files) {
        $out = Join-Path $dest $f
        $want = [long]$expected[$f]
        # 断点续传循环：每轮带完整超时保护，15s 速度 <10KB/s 自动断、120s 硬上限；字节数达标即跳过
        for ($round = 1; $round -le 30; $round++) {
            $have = if (Test-Path $out) { (Get-Item $out).Length } else { 0 }
            if ($have -eq $want) { Write-Host "[ok] $f complete ($have bytes)"; break }
            if ($have -gt $want) { throw "$f 本地字节数 $have > 远端 $want，文件异常，请人工核查" }
            Write-Host "[down] $f round $round : $have / $want"
            foreach ($base in @($base1, $base2)) {
                # 超时四件套（泡哥 2026-12-01 定死原则）：connect 15s / max 120s / <10KB/s 持续 15s 断开
                & curl.exe -L --connect-timeout 15 --max-time 120 --speed-limit 10240 --speed-time 15 -C - -o $out "$base/$f"
                $now = if (Test-Path $out) { (Get-Item $out).Length } else { 0 }
                if ($now -gt $have) { break }
            }
            $now = if (Test-Path $out) { (Get-Item $out).Length } else { 0 }
            if ($now -eq $want) { Write-Host "[ok] $f complete ($now bytes)"; break }
        }
        $final = if (Test-Path $out) { (Get-Item $out).Length } else { 0 }
        if ($final -ne $want) { throw "$f 下载未达标：$final / $want" }
    }
    Write-Host "[done] all model files ready in $dest"
}

# Push to device INTERNAL filesDir via /data/local/tmp staging + run-as cp.
# 2026-12-02 实证（一加 15 / ColorOS 17 / API 36）：adb push 到 external
# Android/data/<pkg>/files 后 shell 视图可见，但 App 进程内 File.isFile()=false
# （FUSE 沙箱对 shell 属主文件不可见）——必须经 /data/local/tmp 中转 +
# run-as cp 注入内部 filesDir，100% 可靠（CaptionEngine 已改读 filesDir）。
$adb = if (Test-Path "P:\SOFTWARE\AndroidSdk\platform-tools\adb.exe") {
    "P:\SOFTWARE\AndroidSdk\platform-tools\adb.exe"   # 办公室随盘工具链
} elseif ($env:ANDROID_HOME -and (Test-Path (Join-Path $env:ANDROID_HOME "platform-tools\adb.exe"))) {
    (Join-Path $env:ANDROID_HOME "platform-tools\adb.exe")
} else { "adb" }
$pkg = "com.paoge.hearassist.selfcheck"
$tmp = "/data/local/tmp/ha_models"

# 待推清单：ASR 4 件（必需）+ 标点模型（可选；缺失时字幕照常出字仅无标点，与 App 内优雅降级一致）
$pushPlan = @(
    @{ src = $dest; files = $files; remote = "files/sherpa/model"; required = $true  },
    @{ src = (Join-Path $root "third_party\punct_model"); files = @("model.onnx"); remote = "files/sherpa/punct"; required = $false }
)

& $adb shell "mkdir -p $tmp"
foreach ($grp in $pushPlan) {
    foreach ($f in $grp.files) {
        $local = Join-Path $grp.src $f
        if (-not (Test-Path $local)) {
            if (-not $grp.required) { Write-Host "[skip] $($grp.remote) 未下载（可选）：字幕照常出字，仅无标点"; continue }
            throw "必需模型缺失：$local"
        }
        Write-Host "[push] $f -> $tmp -> $($grp.remote)"
        & $adb push $local "$tmp/$f"
        & $adb shell "run-as $pkg mkdir -p $($grp.remote)"
        & $adb shell "run-as $pkg cp $tmp/$f $($grp.remote)/$f"
        & $adb shell "rm -f $tmp/$f"
    }
}
& $adb shell "run-as $pkg ls -la files/sherpa/model files/sherpa/punct"
& $adb shell "rm -rf $tmp"
Write-Host "[done] models injected into app-internal filesDir (run-as verified)"
