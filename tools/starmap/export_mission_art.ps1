# Offline export for the 24-unit paths supplied with . Windows PowerShell 7, STA.
# Run from the checkout with pwsh -STA -File mods/HD2Mission/tools/starmap/export_mission_art.ps1
# -UpdateBriefings imports only the names and briefings from the catalog. -Check verifies without writing.
# The source SVG remains editable. Never ship the surrounding presentation or its captions.
using namespace System.Windows
using namespace System.Windows.Media
using namespace System.Windows.Media.Imaging

[CmdletBinding()]
param([switch] $Check, [switch] $UpdateBriefings)
if ($UpdateBriefings -and $Check) { throw 'Use -Check or -UpdateBriefings separately.' }

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName PresentationCore, WindowsBase
$module = (Resolve-Path "$PSScriptRoot/../..").Path
$design = "$module/../../docs/tasks/0017-0021"
$assets = "$module/src/main/resources/assets/hd2mission"
$out = "$assets/textures/gui/mission"
if (-not $Check) { New-Item -ItemType Directory -Path $out -Force | Out-Null }
$catalog = Get-Content -LiteralPath "$design/0019-CATALOG.json" -Raw -Encoding utf8 | ConvertFrom-Json
[xml] $svg = Get-Content -LiteralPath "$design/0019-ICONS.svg" -Raw -Encoding utf8
$locale = Get-Content -LiteralPath "$assets/lang/zh_cn.json" -Raw -Encoding utf8 | ConvertFrom-Json -AsHashtable

function New-Ink([string] $color) {
    return [SolidColorBrush]::new([ColorConverter]::ConvertFromString("#$color"))
}
function New-Gradient([string] $top, [string] $bottom) {
    return [LinearGradientBrush]::new((New-Ink $top).Color, (New-Ink $bottom).Color, 90.0)
}
function New-Painting {
    $script:visual = [DrawingVisual]::new()
    $script:canvas = $script:visual.RenderOpen()
}
function Write-Painting([string] $name, [int] $width=64, [int] $height=64) {
    $script:canvas.Close()
    $bitmap = [RenderTargetBitmap]::new($width, $height, 96, 96, [PixelFormats]::Pbgra32)
    $bitmap.Render($script:visual)
    if ($width -eq 64 -and $name -ne 'plate') {
        # WPF rasterizes premultiplied channels. Preserve coverage but write a pure white tint mask,
        # including the transparent texels, to prevent dark edges during bilinear sampling.
        $stride = 4 * $width
        $mask = [byte[]]::new($stride * $height)
        $bitmap.CopyPixels($mask, $stride, 0)
        for ($i=0; $i -lt $mask.Length; $i+=4) {
            $mask[$i] = $mask[$i+1] = $mask[$i+2] = 255
        }
        $bitmap = [BitmapSource]::Create($width, $height, 96, 96, [PixelFormats]::Bgra32,
            $null, $mask, $stride)
    }
    $encoder = [PngBitmapEncoder]::new()
    $encoder.Frames.Add([BitmapFrame]::Create($bitmap))
    $stream = [IO.MemoryStream]::new()
    try {
        $encoder.Save($stream)
        $bytes = $stream.ToArray()
        $path = "$out/$name.png"
        if ($Check) {
            if (-not [Linq.Enumerable]::SequenceEqual[byte]([IO.File]::ReadAllBytes($path), $bytes)) {
                throw "Raster differs from source: $name"
            }
        } else {
            [IO.File]::WriteAllBytes($path, $bytes)
        }
    } finally { $stream.Dispose() }
}
function Add-Shape([string] $path, [Brush] $brush) {
    $script:canvas.DrawGeometry($brush, $null, [Geometry]::Parse($path))
}
function Add-Stroke([string] $path, [string] $color, [double] $size=1.0) {
    $pen = [Pen]::new((New-Ink $color), $size)
    $pen.LineJoin = [PenLineJoin]::Round
    $pen.StartLineCap = [PenLineCap]::Round
    $pen.EndLineCap = [PenLineCap]::Round
    $script:canvas.DrawGeometry($null, $pen, [Geometry]::Parse($path))
}
function Add-Block([double] $x,[double] $y,[double] $w,[double] $h,[string] $color) {
    $script:canvas.DrawRectangle((New-Ink $color), $null, [Rect]::new($x,$y,$w,$h))
}
function Add-Glow([int] $x, [int] $y, [int] $radius, [string] $color='FF782D') {
    $brush = [RadialGradientBrush]::new((New-Ink "FC$color").Color, (New-Ink "00$color").Color)
    $script:canvas.DrawEllipse($brush, $null, [Point]::new($x,$y), $radius, $radius)
}

$expected = @{}
foreach ($item in $catalog.items) {
    if ($item.id -notmatch '^[MS][0-9]{2}$') { continue }
    $key = $item.iconKey
    if ($key -cne $item.id.ToLowerInvariant() -or $expected.ContainsKey($key)) { throw "Invalid key $key" }
    $expected[$key] = $item.name
    if (-not $item.name -or -not $item.briefing) { throw "Missing player text: $key" }
    if ($UpdateBriefings) {
        $locale["hd2mission.mission.$key.title"] = $item.name
        $locale["hd2mission.mission.$key.briefing"] = $item.briefing
    }
    if ($locale["hd2mission.mission.$key.title"] -cne $item.name -or
            $locale["hd2mission.mission.$key.briefing"] -cne $item.briefing) {
        throw "Chinese text out of sync: $key"
    }
}
if ($expected.Count -ne 30) { throw 'Expected 30 briefings' }
$expected['vitality'] = '生命强化'

foreach ($symbol in $svg.svg.defs.symbol) {
    $id = $symbol.id
    if (-not $expected.ContainsKey($id) -or $symbol.title -cne $expected[$id] -or
            $symbol.viewBox -cne '0 0 24 24' -or @($symbol.path).Count -ne 1 -or
            $symbol.path.fill -cne 'none' -or $symbol.path.stroke -cne 'currentColor' -or
            $symbol.path.'stroke-linejoin' -cne 'round' -or $symbol.path.'stroke-linecap' -cne 'round') {
        throw "Unexpected symbol format: $id"
    }
    New-Painting
    $canvas.PushTransform([ScaleTransform]::new(64.0/24,64.0/24))
    Add-Stroke $symbol.path.d FFFFFF ([double]$symbol.path.'stroke-width')
    $canvas.Pop()
    Write-Painting $id
    $expected.Remove($id)
}
if ($expected.Count) { throw "Missing symbols: $($expected.Keys)" }
if ($UpdateBriefings) {
    $locale | ConvertTo-Json | Set-Content -LiteralPath "$assets/lang/zh_cn.json" -Encoding utf8
}

# The backing plate is not part of the glyph. Selection rings and completion are drawn in game.
New-Painting
Add-Shape 'M32 2L60 18V50L32 64L4 50V18Z' (New-Ink 84071120)
Add-Shape 'M32 1L59 16V47L32 62L5 47V16Z' (New-Gradient ECF8FF 6D7E93)
Add-Shape 'M32 2L58 16V44L32 58L6 44V16Z' (New-Gradient FFFFFF D3DBE6)
Add-Stroke 'M32 4L56 17V43L32 56L8 43V17Z' 708294AA 1.4
Write-Painting plate
New-Painting
Add-Stroke 'M17 20Q18 8 32 8Q46 8 46 21C46 32 32 30 32 41M32 52V54' FFFFFF 6
Write-Painting unknown
New-Painting
Add-Shape 'M13 2H51V18L32 25L13 18Z M17 43L25 46V62L17 56L9 59Z M47 43L39 46V62L47 56L55 59Z' (New-Ink FFFFFF)
Add-Stroke 'M32 13L51 23V42L32 53L13 42V23Z' FFFFFF 5
Add-Shape 'M32 20L36 28L45 29L38 35L40 44L32 40L24 44L26 35L19 29L28 28Z' (New-Ink FFFFFF)
Write-Painting medal
New-Painting
Add-Shape 'M4 48L14 21L24 14L22 31L30 25L32 5L42 15L44 32L49 24L58 30L61 51L43 41L32 60L19 41Z' (New-Ink FFFFFF)
Write-Painting swarm
New-Painting
Add-Stroke 'M32 15a21 21 0 1 0 0 42a21 21 0 1 0 0-42M32 34V23M32 6V12M24 5H40M47 19L53 13' FFFFFF 5
Write-Painting timer

# Original two-colour faction outposts. Layered basalt terraces, dishes, a relay light and a landing strip.
function Write-Outpost([bool] $ember) {
    New-Painting
    if ($ember) {
        $sky = New-Gradient 43304A FF9764
        $ridge = '9C5150'
        $rock = '703F51'
        $glint = 'FFAE65'
        $name = 'flare'
    } else {
        $sky = New-Gradient 394F78 F3B69B
        $ridge = '716D85'
        $rock = '485573'
        $glint = 'FFCE92'
        $name = 'cinder'
    }
    $canvas.DrawRectangle($sky,$null,[Rect]::new(0,0,512,208))
    $sun = if ($ember) { 117 } else { 219 }
    Add-Glow $sun 78 96 $glint
    $canvas.DrawEllipse((New-Ink FFF4D7),$null,[Point]::new($sun,78),29,29)
    $r = [Random]::new(1981)
    for ($i=0;$i -lt 36;$i++) {
        Add-Block ($r.Next(-30,500)) ($r.Next(10,116)) ($r.Next(20,99)) ($r.Next(1,6)) '1FFEEDDA'
    }
    Add-Shape 'M0 111L50 86L90 69L127 91L154 91L208 119L266 83L312 98L350 80L418 97L459 68L512 53V210H0Z' (New-Ink $ridge)
    if ($ember) {
        Add-Shape 'M0 60L19 72L36 48H52L63 81L104 110L144 123L239 123L238 202H0Z' (New-Ink $rock)
        Add-Stroke 'M38 50L25 81L33 87L21 122M48 49L50 77L61 98L60 127' FF993D 3
    }
    for ($i=0;$i -lt 44;$i++) {
        $x = $i*12
        $y = 29 + $r.Next(0,42) + [int](93*[Math]::Sin($i / 44 * [Math]::PI))
        Add-Block $x $y 18 (208 - $y) $rock
        Add-Block $x $y 4 (208 - $y) '1EFFE0CC'
        Add-Block $x $y 18 2 '64FFC6A4'
    }
    # Thin masts and heavy ground cables.
    Add-Stroke 'M100 65Q172 124 225 96M374 109Q413 131 451 64' 2F374A 2
    Add-Stroke 'M99 61V148M451 64V157M215 77V137M419 77V151' 162435 4
    Add-Stroke 'M98 61H100M449 63H453M418 76H420' FFD378 4
    foreach ($p in @(@(99,61),@(451,63),@(419,76))) { Add-Glow $p[0] $p[1] 13 }
    # Communications outpost. Separate lit and unlit faces give the roofs depth.
    Add-Shape 'M0 159L70 134H149L187 119H369L415 138H456L512 165V208H0Z' (New-Gradient 313E58 151D31)
    Add-Block 110 121 151 30 '30405B'
    Add-Block 127 115 135 6 '233149'
    Add-Block 187 92 181 55 '182538'
    Add-Block 174 90 200 7 '425169'
    Add-Block 194 99 81 46 '344459'
    Add-Block 279 83 63 62 '394459'
    Add-Block 290 74 47 13 '1C283B'
    Add-Block 278 81 67 4 '121E33'
    Add-Block 341 93 54 50 '24344B'
    Add-Block 364 116 40 31 '364761'
    Add-Block 278 81 58 1 'FFA057'
    Add-Block 174 90 115 1 'FFA057'
    Add-Block 240 112 51 37 '1B253D'
    Add-Block 249 117 32 31 '090F24'
    Add-Block 252 122 24 27 '6B443D'
    Add-Block 263 123 2 26 'FF7B36'
    Add-Block 281 86 4 20 '687288'
    Add-Block 293 96 37 54 '29334B'
    Add-Block 311 103 3 36 'BD5E3C'
    Add-Shape 'M301 108H323V131L312 138L301 131Z' (New-Ink 873B37)
    Add-Shape 'M305 113L312 117L319 113L312 123Z M305 122L312 126L319 122L312 132Z' (New-Ink F4C992)
    for ($i=0;$i -lt 5;$i++) {
        $x = 194+16*$i
        Add-Block $x 101 11 7 '081827'
        Add-Block $x 102 10 3 $(if ($i -in 1,2,4) {'FFB15D'} else {'777C8B'})
    }
    for ($i=0;$i -lt 3;$i++) {
        Add-Block (348+13*$i) 101 9 5 '0D1728'
        Add-Block (348+13*$i) 103 9 2 'FDB165'
    }
    Add-Glow 266 124 47
    Add-Glow 305 91 22
    Add-Block 249 114 32 3 'FFF3C1'
    Add-Block 298 90 25 2 'FFD478'
    Add-Block 141 128 38 3 'FE9D50'
    Add-Glow 154 130 19
    # Relay dish and receiver lit against the sunset.
    Add-Shape 'M297 76L308 48H320L328 76H319L314 58L306 76Z' (New-Ink 182337)
    Add-Stroke 'M309 55L287 23L300 50M287 23L318 33' 233147 2.6
    Add-Shape 'M267 56L334 15Q347 52 320 60Q288 72 267 56Z' (New-Gradient 2C3548 111C2F)
    Add-Stroke 'M267 56L334 15M271 59L336 19' 637389 2
    Add-Stroke 'M270 54L333 15' FFC270 2
    Add-Glow 287 23 15
    Add-Block 285 21 5 4 'FFF4B9'
    # Foreground path. Perspective converges on the open door.
    Add-Shape 'M0 169L81 148L162 144L245 148H300L385 142L436 147L512 137V208H0Z' (New-Gradient 384256 151A2C)
    Add-Shape 'M240 148L281 148L337 208H72Z' (New-Gradient 995843 414655)
    Add-Stroke 'M244 149L75 207M278 149L337 207' C78357 2
    for ($i=0;$i -lt 95;$i++) {
        $x = $r.Next(0,512)
        $y = $r.Next(157,208)
        $w = $r.Next(3,32)
        if ($x -gt 237-($y-147)*2.9 -and $x -lt 288+($y-147)) {
            Add-Block $x $y $w 2 '22FFDFAC'
        } else {
            $h = $r.Next(3,14)
            Add-Block $x ($y-$h) $w $h '172030'
            Add-Block $x ($y-$h) $w 2 '52607B'
        }
    }
    foreach ($p in @(@(188,163),@(139,178),@(305,163),@(332,187))) {
        Add-Glow $p[0] $p[1] 12
        Add-Block $p[0] $p[1] 6 2 'FFE380'
    }
    for ($i=0;$i -lt 56;$i++) {
        Add-Block ($r.Next(0,512)) ($r.Next(23,190)) 2 1 'A8FFCC6C'
    }
    Write-Painting $name 512 208
}
Write-Outpost $false
Write-Outpost $true
Write-Output '30 mission symbols and briefings, 1 booster, 5 HUD elements, 2 outpost banners.'
