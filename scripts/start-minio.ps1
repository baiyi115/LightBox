$ErrorActionPreference = "Stop"

$bin = "C:\Program Files\minio\bin\minio.exe"
$data = "D:\minio-data"
if (-not (Test-Path $bin)) { throw "MinIO binary not found: $bin" }
if (-not (Test-Path $data)) { throw "MinIO data dir not found: $data" }

# Credentials must come from the environment; a default would leak a weak
# password into every developer machine and invites reuse in production.
$user = if ($env:MINIO_ACCESS_KEY) { $env:MINIO_ACCESS_KEY } elseif ($env:MINIO_ROOT_USER) { $env:MINIO_ROOT_USER } else { $null }
$pass = if ($env:MINIO_SECRET_KEY) { $env:MINIO_SECRET_KEY } elseif ($env:MINIO_ROOT_PASSWORD) { $env:MINIO_ROOT_PASSWORD } else { $null }
if (-not $user -or -not $pass) {
  throw "MinIO credentials missing: set MINIO_ACCESS_KEY/MINIO_SECRET_KEY (or MINIO_ROOT_USER/MINIO_ROOT_PASSWORD) before starting MinIO."
}

try {
  $resp = Invoke-WebRequest -Uri "http://127.0.0.1:9000/minio/health/live" -UseBasicParsing -TimeoutSec 1
  if ($resp.StatusCode -eq 200) {
    Write-Host "MinIO already running on :9000"
    exit 0
  }
} catch {}

Write-Host "Starting local MinIO"
Write-Host "  bin=$bin"
Write-Host "  data=$data"
Write-Host "  user=$user"

$psi = New-Object System.Diagnostics.ProcessStartInfo
$psi.FileName = $bin
$psi.Arguments = "server `"$data`" --address :9000"
$psi.UseShellExecute = $false
$psi.CreateNoWindow = $false
foreach ($entry in [System.Environment]::GetEnvironmentVariables().GetEnumerator()) {
  try { $psi.EnvironmentVariables[$entry.Key] = [string]$entry.Value } catch {}
}
$psi.EnvironmentVariables["MINIO_ROOT_USER"] = $user
$psi.EnvironmentVariables["MINIO_ROOT_PASSWORD"] = $pass

$proc = New-Object System.Diagnostics.Process
$proc.StartInfo = $psi
[void]$proc.Start()
Write-Host "MinIO started pid=$($proc.Id)"
$proc.WaitForExit()
exit $proc.ExitCode
