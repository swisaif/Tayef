<#
.SYNOPSIS
  Sonde une ligne de pixels d'une maquette : suite de segments de couleur quasi uniforme (début, fin, longueur, couleur).

.EXAMPLE
  .\scripts\design\probe-reference.ps1 -Path .\docs\design\tayef-pack-v3.0.0\references\02_home_fr_1920x1080.png -X0 0 -Y0 88 -X1 1919 -Y1 88
#>
param(
    [Parameter(Mandatory = $true)][string]$Path,
    [Parameter(Mandatory = $true)][int]$X0,
    [Parameter(Mandatory = $true)][int]$Y0,
    [Parameter(Mandatory = $true)][int]$X1,
    [Parameter(Mandatory = $true)][int]$Y1,
    [int]$Tolerance = 10,
    [int]$MinRun = 2
)
Add-Type -AssemblyName System.Drawing
$bmp = New-Object System.Drawing.Bitmap((Resolve-Path -LiteralPath $Path).Path)
try {
    $steps = [Math]::Max([Math]::Abs($X1 - $X0), [Math]::Abs($Y1 - $Y0))
    $runs = New-Object System.Collections.Generic.List[object]
    $cur = $null
    for ($i = 0; $i -le $steps; $i++) {
        $x = [int][Math]::Round($X0 + ($X1 - $X0) * $i / [Math]::Max(1, $steps))
        $y = [int][Math]::Round($Y0 + ($Y1 - $Y0) * $i / [Math]::Max(1, $steps))
        if ($x -lt 0 -or $y -lt 0 -or $x -ge $bmp.Width -or $y -ge $bmp.Height) { continue }
        $c = $bmp.GetPixel($x, $y)
        if ($cur -and ([Math]::Abs($c.R - $cur.R) -le $Tolerance) -and ([Math]::Abs($c.G - $cur.G) -le $Tolerance) -and ([Math]::Abs($c.B - $cur.B) -le $Tolerance)) {
            $cur.EndX = $x; $cur.EndY = $y; $cur.Len++
        } else {
            $cur = [pscustomobject]@{ StartX = $x; StartY = $y; EndX = $x; EndY = $y; Len = 1; R = $c.R; G = $c.G; B = $c.B }
            $runs.Add($cur)
        }
    }
    foreach ($r in $runs) {
        if ($r.Len -ge $MinRun) {
            "({0},{1})->({2},{3}) len={4} #{5:X2}{6:X2}{7:X2}" -f $r.StartX, $r.StartY, $r.EndX, $r.EndY, $r.Len, $r.R, $r.G, $r.B
        }
    }
} finally {
    $bmp.Dispose()
}

