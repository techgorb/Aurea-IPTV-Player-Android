# Capture both output streams without converting native stderr into PowerShell ErrorRecords.
# This is compatible with Windows PowerShell 5.1 and PowerShell 7+.
function Invoke-CapturedNativeProcess {
    [CmdletBinding()]
    param(
        [Parameter(Mandatory = $true)][string]$FilePath,
        [string]$Arguments = ''
    )

    if (-not (Test-Path -LiteralPath $FilePath)) {
        throw "Native executable not found: $FilePath"
    }

    $startInfo = New-Object System.Diagnostics.ProcessStartInfo
    $extension = [System.IO.Path]::GetExtension($FilePath)
    if ($extension -ieq '.bat' -or $extension -ieq '.cmd') {
        # Windows cannot start a batch file directly when UseShellExecute is false.
        # Route it through cmd.exe while retaining redirected stdout/stderr capture.
        $commandProcessor = $env:ComSpec
        if ([string]::IsNullOrWhiteSpace($commandProcessor) -or -not (Test-Path -LiteralPath $commandProcessor)) {
            $cmdCommand = Get-Command cmd.exe -ErrorAction Stop | Select-Object -First 1
            $commandProcessor = $cmdCommand.Source
        }
        $batchCommand = '"{0}"' -f $FilePath
        if (-not [string]::IsNullOrWhiteSpace($Arguments)) { $batchCommand += ' ' + $Arguments }
        $startInfo.FileName = $commandProcessor
        $startInfo.Arguments = '/d /s /c "{0}"' -f $batchCommand
    } else {
        $startInfo.FileName = $FilePath
        $startInfo.Arguments = $Arguments
    }
    $startInfo.UseShellExecute = $false
    $startInfo.CreateNoWindow = $true
    $startInfo.RedirectStandardOutput = $true
    $startInfo.RedirectStandardError = $true

    $process = New-Object System.Diagnostics.Process
    $process.StartInfo = $startInfo
    try {
        if (-not $process.Start()) {
            throw "Could not start native process: $FilePath"
        }

        # Drain both redirected pipes concurrently to prevent a child-process pipe deadlock.
        $stdoutTask = $process.StandardOutput.ReadToEndAsync()
        $stderrTask = $process.StandardError.ReadToEndAsync()
        $process.WaitForExit()

        return [pscustomobject]@{
            ExitCode = $process.ExitCode
            StandardOutput = $stdoutTask.GetAwaiter().GetResult()
            StandardError = $stderrTask.GetAwaiter().GetResult()
        }
    }
    finally {
        $process.Dispose()
    }
}
