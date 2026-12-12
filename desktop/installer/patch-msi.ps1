<#
jpackage's MSI has no "close the running app" step. Windows Installer therefore cannot delete the
jars and DLLs the running JVM has open, and it treats those failed deletions as success: the
uninstall reports that it removed the product while leaving the whole install on disk.

This script adds that missing step to the packaged database:

  CustomAction  ArchiveTuneQuitRunning  type 82 (installed executable, ignore exit code) with
                Target "--quit"
  Sequence      3490, immediately before RemoveFiles (3500), only when the product is already
                installed: on a first install the launcher does not exist yet at that point.

The launcher is the same executable this app ships, so the uninstall needs no extra binary and no
taskkill. Running it with --quit writes a request the running window polls and then waits for the
window to exit (falling back to a terminate after a grace period).

Editing an msi database directly is unsupported by Microsoft, so the change is deliberately
additive: two rows, no existing row touched, and running the script twice is a no-op.
#>
param(
    [Parameter(Mandatory = $true)][string]$Msi
)

$ErrorActionPreference = 'Stop'

if (-not (Test-Path $Msi)) { throw "no MSI at $Msi" }

$installer = New-Object -ComObject WindowsInstaller.Installer
# 1 = msiOpenDatabaseModeTransact: every change is committed at the end, so a failure leaves the
# package untouched instead of half-patched.
$db = $installer.GetType().InvokeMember('OpenDatabase', 'InvokeMethod', $null, $installer, @($Msi, 1))

function Query([string]$sql) {
    $view = $db.GetType().InvokeMember('OpenView', 'InvokeMethod', $null, $db, @($sql))
    $view.GetType().InvokeMember('Execute', 'InvokeMethod', $null, $view, $null) | Out-Null
    $records = @()
    while ($true) {
        $record = $view.GetType().InvokeMember('Fetch', 'InvokeMethod', $null, $view, $null)
        if ($null -eq $record) { break }
        $count = $record.GetType().InvokeMember('FieldCount', 'GetProperty', $null, $record, $null)
        $row = @()
        for ($i = 1; $i -le $count; $i++) {
            $row += [string]$record.GetType().InvokeMember('StringData', 'GetProperty', $null, $record, @($i))
        }
        $records += , $row
    }
    $view.GetType().InvokeMember('Close', 'InvokeMethod', $null, $view, $null) | Out-Null
    $records
}

function Execute([string]$sql) {
    $view = $db.GetType().InvokeMember('OpenView', 'InvokeMethod', $null, $db, @($sql))
    $view.GetType().InvokeMember('Execute', 'InvokeMethod', $null, $view, $null) | Out-Null
    $view.GetType().InvokeMember('Close', 'InvokeMethod', $null, $view, $null) | Out-Null
}

if (@(Query "SELECT ``Action`` FROM ``CustomAction`` WHERE ``Action``='ArchiveTuneQuitRunning'").Count -gt 0) {
    Write-Output "[msi] $([System.IO.Path]::GetFileName($Msi)) already has the quit action"
    exit 0
}

# The File table's FileName is a short|long pair ("4itypgny.exe|ArchiveTune.exe") whose short half
# is randomised per build, and the MSI SQL subset has no LIKE, so the match happens here.
$launcher =
    Query "SELECT ``File``,``FileName`` FROM ``File``" |
        Where-Object { $_[1] -eq 'ArchiveTune.exe' -or $_[1] -like '*|ArchiveTune.exe' } |
        Select-Object -First 1
if (-not $launcher) { throw "ArchiveTune.exe is not in the MSI's File table" }
$fileKey = $launcher[0]

# 82 = 18 (executable from an installed file) + 64 (continue on a non-zero exit). The helper's
# exit code is not what decides whether the product may be removed.
Execute "INSERT INTO ``CustomAction`` (``Action``,``Type``,``Source``,``Target``) VALUES ('ArchiveTuneQuitRunning',82,'$fileKey','--quit')"
# `Installed` is false on a first install, where the launcher being asked to quit does not exist
# yet; it is true for an upgrade and for an uninstall, which are the two cases that need it.
Execute "INSERT INTO ``InstallExecuteSequence`` (``Action``,``Condition``,``Sequence``) VALUES ('ArchiveTuneQuitRunning','Installed',3490)"

$db.GetType().InvokeMember('Commit', 'InvokeMethod', $null, $db, $null)
Write-Output "[msi] added the quit-before-remove action to $([System.IO.Path]::GetFileName($Msi)) (file key $fileKey)"
