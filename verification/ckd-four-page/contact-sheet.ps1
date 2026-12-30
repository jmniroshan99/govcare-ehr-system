param(
  [Parameter(Mandatory=$true)][string]$RenderedDirectory,
  [Parameter(Mandatory=$true)][string]$OutputPng
)
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$renderedPath = (Resolve-Path -LiteralPath $RenderedDirectory).Path
$geometry = Get-Content -LiteralPath (Join-Path $renderedPath 'geometry.json') -Raw | ConvertFrom-Json
$pageCount = [int]$geometry.pages
if ($pageCount -lt 1) { throw 'The rendered report has no pages.' }
$columns = 2
$thumbWidth = 450
$thumbHeight = 637
$padding = 8
$labelHeight = 22
$tileWidth = $thumbWidth + 2 * $padding
$tileHeight = $thumbHeight + 2 * $padding + $labelHeight
$rows = [int][Math]::Ceiling($pageCount / [double]$columns)
$outputPath = [IO.Path]::GetFullPath($OutputPng)
[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($outputPath)) | Out-Null
$canvas = New-Object Drawing.Bitmap ($columns * $tileWidth),($rows * $tileHeight)
$graphics = [Drawing.Graphics]::FromImage($canvas)
$font = New-Object Drawing.Font 'Arial',9
$brush = New-Object Drawing.SolidBrush ([Drawing.ColorTranslator]::FromHtml('#183642'))
try {
  $graphics.Clear([Drawing.ColorTranslator]::FromHtml('#e1e9ee'))
  $graphics.InterpolationMode = [Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
  $graphics.PixelOffsetMode = [Drawing.Drawing2D.PixelOffsetMode]::HighQuality
  $graphics.TextRenderingHint = [Drawing.Text.TextRenderingHint]::AntiAliasGridFit
  for ($page = 1; $page -le $pageCount; $page++) {
    $sourcePath = Join-Path $renderedPath ('page-{0:D2}.png' -f $page)
    if (-not (Test-Path -LiteralPath $sourcePath)) { throw "Missing rendered page: $sourcePath" }
    $source = [Drawing.Image]::FromFile($sourcePath)
    try {
      $tileX = (($page - 1) % $columns) * $tileWidth
      $tileY = [Math]::Floor(($page - 1) / [double]$columns) * $tileHeight
      $scale = [Math]::Min($thumbWidth / [double]$source.Width,$thumbHeight / [double]$source.Height)
      $width = [int][Math]::Round($source.Width * $scale)
      $height = [int][Math]::Round($source.Height * $scale)
      $x = [int]($tileX + $padding + ($thumbWidth - $width) / 2)
      $y = [int]($tileY + $padding + $labelHeight)
      $graphics.DrawString(('Page {0} / {1}' -f $page,$pageCount),$font,$brush,[single]($tileX + $padding),[single]($tileY + $padding))
      $rectangle = New-Object Drawing.Rectangle $x,$y,$width,$height
      $graphics.DrawImage($source,$rectangle)
    } finally { $source.Dispose() }
  }
  $canvas.Save($outputPath,[Drawing.Imaging.ImageFormat]::Png)
} finally {
  $brush.Dispose()
  $font.Dispose()
  $graphics.Dispose()
  $canvas.Dispose()
}
'Created all-page preview: {0} ({1} pages)' -f $outputPath,$pageCount
