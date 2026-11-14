<#
.SYNOPSIS
  Analyse locale d'une maquette PNG : textes avec positions (OCR Windows) + carte ASCII des couleurs + rectangles saillants.

.DESCRIPTION
  Outil de développement sans réseau ni secret. Il sert à vérifier qu'un écran de l'application correspond à une maquette
  (comparer les textes, positions et couleurs d'une capture d'écran de l'appareil avec la maquette de référence).
  - OCR : moteur Windows.Media.Ocr (langues installées sur le poste, fr-FR au minimum) ; l'arabe n'est lu que si le
    module de langue Windows correspondant est installé.
  - Carte : couleur dominante par cellule, classée dans la palette Tayef v3 (voir -Cols et -Rows).
  - Rectangles : régions de couleur quasi uniforme (cartes, tuiles, boutons) avec position, taille et couleur moyenne.

.EXAMPLE
  .\scripts\design\analyze-reference.ps1 -Path .\docs\design\tayef-pack-v3.0.0\references\02_home_fr_1920x1080.png -Cols 160 -Rows 54

.EXAMPLE
  # Sortie dans un fichier (UTF-8)
  .\scripts\design\analyze-reference.ps1 -Path .\capture.png -OutFile .\capture.analysis.txt
#>
param(
    [Parameter(Mandatory = $true)][string]$Path,
    [string]$OutFile = "",
    [int]$Cols = 160,
    [int]$Rows = 54,
    [int]$MinW = 60,
    [int]$MinH = 36,
    [string]$Lang = "fr"
)

$ErrorActionPreference = "Stop"
$full = (Resolve-Path -LiteralPath $Path).Path
$text = New-Object System.Text.StringBuilder
[void]$text.AppendLine("# Analyse de " + (Split-Path $full -Leaf))

# ---------- 1) OCR (WinRT) ----------
function Invoke-TayefOcr([string]$ImagePath, [string]$Language) {
    Add-Type -AssemblyName System.Runtime.WindowsRuntime
    $null = [Windows.Storage.StorageFile, Windows.Storage, ContentType = WindowsRuntime]
    $null = [Windows.Media.Ocr.OcrEngine, Windows.Foundation, ContentType = WindowsRuntime]
    $null = [Windows.Graphics.Imaging.BitmapDecoder, Windows.Graphics, ContentType = WindowsRuntime]
    $null = [Windows.Graphics.Imaging.SoftwareBitmap, Windows.Graphics, ContentType = WindowsRuntime]
    $null = [Windows.Globalization.Language, Windows.Globalization, ContentType = WindowsRuntime]
    $null = [Windows.Storage.Streams.IRandomAccessStream, Windows.Storage.Streams, ContentType = WindowsRuntime]

    $asTaskGeneric = ([System.WindowsRuntimeSystemExtensions].GetMethods() |
        Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
    function Await($WinRtTask, $ResultType) {
        $netTask = $asTaskGeneric.MakeGenericMethod($ResultType).Invoke($null, @($WinRtTask))
        $netTask.Wait(-1) | Out-Null
        $netTask.Result
    }

    $file = Await ([Windows.Storage.StorageFile]::GetFileFromPathAsync($ImagePath)) ([Windows.Storage.StorageFile])
    $stream = Await ($file.OpenAsync([Windows.Storage.FileAccessMode]::Read)) ([Windows.Storage.Streams.IRandomAccessStream])
    $decoder = Await ([Windows.Graphics.Imaging.BitmapDecoder]::CreateAsync($stream)) ([Windows.Graphics.Imaging.BitmapDecoder])
    $bitmap = Await ($decoder.GetSoftwareBitmapAsync()) ([Windows.Graphics.Imaging.SoftwareBitmap])

    # Attention : PowerShell ne distingue pas la casse des variables ($Language et $language seraient la même).
    $ocrLanguage = [Windows.Globalization.Language]::new($Language)
    if ([Windows.Media.Ocr.OcrEngine]::IsLanguageSupported($ocrLanguage)) {
        $engine = [Windows.Media.Ocr.OcrEngine]::TryCreateFromLanguage($ocrLanguage)
    } else {
        $engine = [Windows.Media.Ocr.OcrEngine]::TryCreateFromUserProfileLanguages()
    }
    if (-not $engine) { return @("OCR indisponible sur ce poste.") }
    $result = Await ($engine.RecognizeAsync($bitmap)) ([Windows.Media.Ocr.OcrResult])
    $lines = @()
    foreach ($line in $result.Lines) {
        $words = $line.Words | ForEach-Object {
            "{0}@({1:N0},{2:N0},{3:N0}x{4:N0})" -f $_.Text, $_.BoundingRect.X, $_.BoundingRect.Y, $_.BoundingRect.Width, $_.BoundingRect.Height
        }
        $lines += ($words -join " ")
    }
    return $lines
}

[void]$text.AppendLine("")
[void]$text.AppendLine("## Textes (OCR, mot@(x,y,largeur x hauteur) en pixels de l'image)")
try {
    foreach ($l in (Invoke-TayefOcr $full $Lang)) { [void]$text.AppendLine(($l -replace [char]0x202F, '' -replace [char]0x00A0, '')) }
} catch {
    [void]$text.AppendLine("OCR en erreur : " + $_.Exception.Message)
}

# ---------- 2) Carte ASCII et rectangles ----------
Add-Type -AssemblyName System.Drawing
if (-not ("TayefLayout" -as [type])) {
Add-Type -TypeDefinition @"
using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Imaging;
using System.Text;

public static class TayefLayout {
    static readonly string[] Names = { "fond", "fond2", "surface", "surface relevee", "turquoise", "violet", "texte", "texte discret", "danger", "avertissement", "noir", "blanc" };
    static readonly int[][] Palette = {
        new[]{0x09,0x0F,0x1D}, new[]{0x0D,0x16,0x28}, new[]{0x17,0x22,0x38}, new[]{0x20,0x2E,0x49},
        new[]{0x37,0xE2,0xCF}, new[]{0x95,0x80,0xFF}, new[]{0xF4,0xF7,0xFB}, new[]{0x93,0xA4,0xBC},
        new[]{0xFF,0x6B,0x7A}, new[]{0xFF,0xC7,0x66}, new[]{0x00,0x00,0x00}, new[]{0xFF,0xFF,0xFF}
    };
    static readonly char[] Symbols = { '.', ',', 's', 'r', 'T', 'V', 'W', 'm', 'D', 'Y', 'k', 'w' };

    static int Nearest(int r, int g, int b, out int dist) {
        int best = -1; int bestD = int.MaxValue;
        for (int i = 0; i < Palette.Length; i++) {
            int dr = r - Palette[i][0], dg = g - Palette[i][1], db = b - Palette[i][2];
            int d = dr*dr + dg*dg + db*db;
            if (d < bestD) { bestD = d; best = i; }
        }
        dist = (int)Math.Sqrt(bestD);
        return best;
    }

    public static string Run(string path, int cols, int rows, int minW, int minH) {
        var sb = new StringBuilder();
        using (var bmp = new Bitmap(path)) {
            int w = bmp.Width, h = bmp.Height;
            var data = bmp.LockBits(new Rectangle(0, 0, w, h), ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
            int stride = data.Stride;
            var bytes = new byte[stride * h];
            System.Runtime.InteropServices.Marshal.Copy(data.Scan0, bytes, 0, bytes.Length);
            bmp.UnlockBits(data);
            sb.AppendFormat("Image {0}x{1} px\n\n", w, h);

            int cw = Math.Max(1, w / cols), ch = Math.Max(1, h / rows);
            sb.AppendFormat("## Carte des couleurs dominantes ({0} colonnes x {1} lignes, cellule {2}x{3} px)\n", cols, rows, cw, ch);
            sb.Append("Legende : '.' fond #090F1D, ',' fond2 #0D1628, 's' surface #172238, 'r' surface relevee #202E49, 'T' turquoise #37E2CF, 'V' violet #9580FF, 'W' texte clair, 'm' texte discret, 'D' rose/danger, 'Y' ambre, 'x' autre (image, degrade)\n");
            for (int cy = 0; cy < rows; cy++) {
                var line = new StringBuilder();
                for (int cx = 0; cx < cols; cx++) {
                    var counts = new Dictionary<int,int>();
                    for (int y = cy*ch; y < Math.Min(h, (cy+1)*ch); y += 2) {
                        for (int x = cx*cw; x < Math.Min(w, (cx+1)*cw); x += 2) {
                            int i = y*stride + x*4;
                            int b = bytes[i], g = bytes[i+1], r = bytes[i+2];
                            int d; int n = Nearest(r, g, b, out d);
                            int key = d <= 22 ? n : 99;
                            int c; counts.TryGetValue(key, out c); counts[key] = c + 1;
                        }
                    }
                    int bestKey = 99, bestCount = -1;
                    foreach (var kv in counts) {
                        int v = kv.Value;
                        if (kv.Key == 4 || kv.Key == 5 || kv.Key == 6 || kv.Key == 7 || kv.Key == 8 || kv.Key == 9 || kv.Key == 11) v = v * 4;
                        if (v > bestCount) { bestCount = v; bestKey = kv.Key; }
                    }
                    line.Append(bestKey == 99 ? 'x' : Symbols[bestKey]);
                }
                sb.AppendLine(line.ToString());
            }

            var label = new int[w * h];
            var q = new int[w * h];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int i = y*stride + x*4; q[y*w+x] = ((bytes[i+2] >> 4) << 8) | ((bytes[i+1] >> 4) << 4) | (bytes[i] >> 4);
            }
            var stack = new Stack<int>();
            var rects = new List<string>();
            int next = 1;
            for (int y0 = 0; y0 < h; y0 += 3) for (int x0 = 0; x0 < w; x0 += 3) {
                int s = y0*w + x0; if (label[s] != 0) continue;
                int key = q[s]; int id = next++;
                int minX = x0, maxX = x0, minY = y0, maxY = y0; long area = 0; long sr = 0, sg = 0, sbb = 0;
                label[s] = id; stack.Push(s);
                while (stack.Count > 0) {
                    int p = stack.Pop(); int px = p % w, py = p / w; area++;
                    int pi = py*stride + px*4; sr += bytes[pi+2]; sg += bytes[pi+1]; sbb += bytes[pi];
                    if (px < minX) minX = px; if (px > maxX) maxX = px; if (py < minY) minY = py; if (py > maxY) maxY = py;
                    if (px > 0 && label[p-1] == 0 && q[p-1] == key) { label[p-1] = id; stack.Push(p-1); }
                    if (px < w-1 && label[p+1] == 0 && q[p+1] == key) { label[p+1] = id; stack.Push(p+1); }
                    if (py > 0 && label[p-w] == 0 && q[p-w] == key) { label[p-w] = id; stack.Push(p-w); }
                    if (py < h-1 && label[p+w] == 0 && q[p+w] == key) { label[p+w] = id; stack.Push(p+w); }
                }
                int bw = maxX - minX + 1, bh = maxY - minY + 1;
                if (bw >= minW && bh >= minH && area >= (long)(bw*bh*0.80)) {
                    int mr = (int)(sr/area), mg = (int)(sg/area), mb = (int)(sbb/area);
                    int d; int n = Nearest(mr, mg, mb, out d);
                    rects.Add(string.Format("rect x={0,4} y={1,4} w={2,4} h={3,4} couleur=#{4:X2}{5:X2}{6:X2} (~{7})", minX, minY, bw, bh, mr, mg, mb, d <= 28 ? Names[n] : "autre"));
                }
            }
            rects.Sort(StringComparer.Ordinal);
            sb.AppendFormat("\n## Rectangles saillants (>= {0}x{1} px, remplissage >= 80 %) : {2}\n", minW, minH, rects.Count);
            foreach (var r in rects) sb.AppendLine(r);
        }
        return sb.ToString();
    }
}
"@ -ReferencedAssemblies System.Drawing
}

[void]$text.AppendLine("")
[void]$text.Append([TayefLayout]::Run($full, $Cols, $Rows, $MinW, $MinH))

if ($OutFile) {
    [System.IO.File]::WriteAllText($OutFile, $text.ToString(), (New-Object System.Text.UTF8Encoding($false)))
    Write-Output ("Analyse écrite : " + $OutFile)
} else {
    Write-Output $text.ToString()
}


