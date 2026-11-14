<#
.SYNOPSIS
  Envoie la source de test locale du propriétaire vers l'appareil de debug (stockage privé de l'application), pour que le
  formulaire « Ajouter une source » soit pré-rempli. Aucun secret dans ce script : il ne lit, n'affiche ni ne journalise le
  contenu du fichier source.

.DESCRIPTION
  Source (hors dépôt) : %USERPROFILE%\.iptv-dev\dev-source.json   (modèle fictif : dev-source.example.json à la racine du dépôt)
  Destination         : <stockage privé de l'application>/files/dev-source.json, via adb push puis run-as.
  Le build debug est nécessaire : run-as n'accepte que les applications debuggables. La lecture côté application n'existe que
  dans le source set app/src/debug.

  Rejouer le « premier lancement » : -Reset efface d'abord les données de l'application (pm clear : identifiants enregistrés,
  progression, favoris, caches), puis repousse la source de test. À utiliser pour vérifier que l'écran de connexion n'apparaît
  qu'à la première ouverture.

.PARAMETER Device
  Adresse ip:port du boîtier ; lance « adb connect » avant l'envoi.
.PARAMETER Serial
  Numéro de série adb (si plusieurs appareils sont connectés).
.PARAMETER Package
  Identifiant de l'application (défaut : fr.swisaif.tayef).
.PARAMETER Reset
  Efface les données de l'application avant l'envoi (pm clear).
.PARAMETER DryRun
  Affiche les étapes sans lire ni envoyer le fichier.

.EXAMPLE
  .\scripts\push-dev-source.ps1 -Device 192.168.1.133:5555
.EXAMPLE
  .\scripts\push-dev-source.ps1 -Reset
#>
[CmdletBinding()]
param(
    [string]$Device = "",
    [string]$Serial = "",
    [string]$Package = "fr.swisaif.tayef",
    [switch]$Reset,
    [switch]$DryRun
)

$ErrorActionPreference = "Stop"

function Fail([string]$Message) {
    Write-Host ("Erreur : " + $Message) -ForegroundColor Red
    exit 1
}

function Step([string]$Message) { Write-Host ("- " + $Message) }

# --- adb ---
$adb = $null
$cmd = Get-Command adb -ErrorAction SilentlyContinue
if ($cmd) { $adb = $cmd.Source }
if (-not $adb) {
    $candidate = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
    if (Test-Path -LiteralPath $candidate) { $adb = $candidate }
}
if (-not $adb) { Fail "adb introuvable (PATH ou %LOCALAPPDATA%\Android\Sdk\platform-tools)." }
Step "adb : $adb"

$source = Join-Path $env:USERPROFILE ".iptv-dev\dev-source.json"
$tempRemote = "/data/local/tmp/tayef-dev-source.json"

if ($DryRun) {
    Step "DryRun : aucune lecture du fichier source, aucun envoi."
    if ($Device) { Step "adb connect $Device" }
    if ($Reset) { Step "adb shell pm clear $Package (efface les données de l'application)" }
    Step "adb push <fichier source> $tempRemote"
    Step "adb shell run-as $Package cp $tempRemote files/dev-source.json"
    Step "adb shell rm $tempRemote"
    Write-Host "DryRun terminé." -ForegroundColor Green
    exit 0
}

if (-not (Test-Path -LiteralPath $source)) {
    Fail ("fichier source absent : $source`nCrée-le à partir de dev-source.example.json (à la racine du dépôt) en y mettant TES valeurs ; ce fichier reste hors du dépôt.")
}

function Invoke-Adb {
    param([string[]]$Arguments)
    $full = @()
    if ($Serial) { $full += @("-s", $Serial) }
    $full += $Arguments
    $output = & $adb @full 2>&1
    [pscustomobject]@{ Code = $LASTEXITCODE; Output = ($output | Out-String).Trim() }
}

if ($Device) {
    Step "adb connect $Device"
    $r = Invoke-Adb @("connect", $Device)
    if ($r.Code -ne 0 -or $r.Output -match "failed|cannot") { Fail ("connexion impossible : " + $r.Output) }
}

# Un seul appareil attendu (ou -Serial).
$devices = @((& $adb devices) | Select-Object -Skip 1 | Where-Object { $_ -match "\sdevice$" })
if (-not $Serial) {
    if ($devices.Count -eq 0) { Fail "aucun appareil connecté (adb devices). Utilise -Device ip:port." }
    if ($devices.Count -gt 1) { Fail "plusieurs appareils connectés : précise -Serial." }
}

# L'application doit être installée (build debug).
$pkg = Invoke-Adb @("shell", "pm", "list", "packages", $Package)
if ($pkg.Output -notmatch [regex]::Escape("package:$Package")) {
    Fail "l'application $Package n'est pas installée : installe d'abord le build debug depuis Android Studio."
}

if ($Reset) {
    Step "pm clear $Package (données de l'application effacées : premier lancement rejoué)"
    $r = Invoke-Adb @("shell", "pm", "clear", $Package)
    if ($r.Code -ne 0 -or $r.Output -notmatch "Success") { Fail ("pm clear a échoué : " + $r.Output) }
}

Step "envoi du fichier (contenu non affiché)"
$r = Invoke-Adb @("push", $source, $tempRemote)
if ($r.Code -ne 0) { Fail "adb push a échoué." }

Step "copie dans le stockage privé de l'application (run-as)"
$r = Invoke-Adb @("shell", "run-as", $Package, "cp", $tempRemote, "files/dev-source.json")
if ($r.Code -ne 0 -or $r.Output) {
    # Repli : redirection d'entrée, sans passer par le dossier temporaire lisible par run-as.
    Step "repli par redirection d'entrée"
    $serialArg = ""
    if ($Serial) { $serialArg = "-s `"$Serial`" " }
    $cmdLine = "`"$adb`" $serialArg" + "exec-in run-as $Package sh -c `"cat > files/dev-source.json`" < `"$source`""
    $out = cmd /c $cmdLine 2>&1
    if ($LASTEXITCODE -ne 0) { Fail "la copie dans l'application a échoué (l'application doit être un build debug)." }
}

$null = Invoke-Adb @("shell", "rm", "-f", $tempRemote)

$check = Invoke-Adb @("shell", "run-as", $Package, "ls", "files/dev-source.json")
if ($check.Output -notmatch "dev-source.json") { Fail "le fichier n'est pas présent dans l'application après l'envoi." }

Write-Host "Source de test envoyée. Ouvre l'application : le formulaire de connexion est pré-rempli." -ForegroundColor Green
if ($Reset) { Write-Host "Données effacées : l'écran de connexion s'affiche à la première ouverture seulement ; rouvre ensuite l'application pour vérifier qu'il ne revient pas." }

