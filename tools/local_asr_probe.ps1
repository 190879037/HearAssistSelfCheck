# 本机离线转写探针：System.Speech + zh-CN 引擎
# 全程本地，不联网、不外发
param(
    [string]$Wav,
    [double]$MaxSec = 60.0,
    [string]$OutJson
)
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Speech

$t0 = Get-Date
$eng = New-Object System.Speech.Recognition.SpeechRecognitionEngine(
    [System.Globalization.CultureInfo]::GetCultureInfo("zh-CN"))
$eng.LoadGrammar((New-Object System.Speech.Recognition.DictationGrammar))
$eng.InitialSilenceTimeout = [TimeSpan]::FromSeconds(3)
$eng.BabbleTimeout = [TimeSpan]::FromSeconds(0)
$eng.EndSilenceTimeout = [TimeSpan]::FromMilliseconds(600)
$eng.SetInputToWaveFile($Wav)

$rows = New-Object System.Collections.ArrayList
$n = 0

function ToMs([TimeSpan]$t) { [int][Math]::Round($t.TotalMilliseconds) }

while ($true) {
    $res = $null
    try {
        $res = $eng.Recognize()
    } catch {
        Write-Output ("[ERR] " + $_.Exception.Message)
        break
    }
    if ($null -eq $res) { break }
    $pos  = ToMs $res.AudioPosition
    $dur  = ToMs $res.AudioDuration
    if ($pos -gt ($MaxSec * 1000)) { break }
    $txt = $res.Text
    $conf = $res.Confidence
    $null = $rows.Add([pscustomobject]@{
        idx = $n
        ts_start_ms = $pos
        ts_end_ms = $pos + $dur
        confidence = [Math]::Round($conf, 3)
        text_len = $txt.Length
        text = $txt
    })
    $n++
    if ($n -ge 200) { break }
}

$elapsed = ((Get-Date) - $t0).TotalSeconds
Write-Output ("[DONE] segments=$n elapsed=" + [Math]::Round($elapsed,1) + "s")

$rows | Select-Object -First 12 | ForEach-Object {
    Write-Output ("  seg{0,3} {1,7}ms-{2,7}ms conf={3} len={4} | {5}" -f `
        $_.idx, $_.ts_start_ms, $_.ts_end_ms, $_.confidence, $_.text_len, $_.text)
}

if ($OutJson) {
    $rows | ConvertTo-Json -Depth 4 | Set-Content -Path $OutJson -Encoding UTF8
    Write-Output ("[SAVED] " + $OutJson)
}
