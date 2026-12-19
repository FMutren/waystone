$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

$javac = (Get-Command javac -ErrorAction SilentlyContinue)
if (-not $javac) { throw '未找到 javac，请安装 JDK 25 并加入 PATH。' }
$jar = (Get-Command jar -ErrorAction SilentlyContinue)
if (-not $jar) { throw '未找到 jar 工具，请安装 JDK 25 并加入 PATH。' }

$buildDir = Join-Path $root 'build'
$classes = Join-Path $buildDir 'classes'
$staging = Join-Path $buildDir 'staging'
$outDir = Join-Path $buildDir 'libs'
if (Test-Path $buildDir) { Remove-Item -Recurse -Force $buildDir }
New-Item -ItemType Directory -Force -Path $classes, $staging, $outDir | Out-Null

$libs = Get-ChildItem (Join-Path $root 'libs') -Filter *.jar -File
$sqliteJar = ($libs | Where-Object { $_.Name -eq 'sqlite-jdbc.jar' }).FullName
if (-not $sqliteJar) { throw '缺少 libs/sqlite-jdbc.jar' }
$compileJars = $libs | Where-Object { $_.Name -ne 'sqlite-jdbc.jar' } | ForEach-Object { $_.FullName }
$classpath = ($compileJars -join ';')

$sources = Get-ChildItem (Join-Path $root 'src\main\java') -Recurse -Filter *.java -File | ForEach-Object { $_.FullName }
Write-Host "编译 $($sources.Count) 个 Java 源文件..."
$previousErrorAction = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$compileOutput = & $javac.Source -encoding UTF-8 --release 25 -nowarn -cp $classpath -d $classes @sources 2>&1
$compileCode = $LASTEXITCODE
$ErrorActionPreference = $previousErrorAction
if ($compileOutput) { $compileOutput | ForEach-Object { Write-Host $_ } }
if ($compileCode -ne 0) { throw 'javac 编译失败' }

Copy-Item -Path (Join-Path $root 'src\main\resources\*') -Destination $classes -Recurse -Force
Copy-Item -Path (Join-Path $classes '*') -Destination $staging -Recurse -Force

# 把 SQLite JDBC 驱动（含 Windows/Linux 原生库）打进插件包，避免服务器缺驱动
Push-Location $staging
try {
    $ErrorActionPreference = 'Continue'
    $extractOutput = & $jar.Source xf $sqliteJar 2>&1
    $extractCode = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($extractOutput) { $extractOutput | ForEach-Object { Write-Host $_ } }
    if ($extractCode -ne 0) { throw '解包 SQLite JDBC 失败' }
    $remove = @(
        'META-INF\MANIFEST.MF',
        'module-info.class'
    )
    foreach ($rel in $remove) {
        $p = Join-Path $staging $rel
        if (Test-Path $p) { Remove-Item -Force $p }
    }
    $meta = Join-Path $staging 'META-INF'
    if (Test-Path $meta) {
        Get-ChildItem $meta -File -ErrorAction SilentlyContinue |
            Where-Object { $_.Name -match '^MANIFEST\.MF$|\.(SF|RSA|DSA)$' } |
            Remove-Item -Force -ErrorAction SilentlyContinue
    }
} finally {
    Pop-Location
}

$outJar = Join-Path $outDir 'waystone-1.0.0.jar'
$ErrorActionPreference = 'Continue'
$jarOutput = & $jar.Source --create --file $outJar -C $staging . 2>&1
$jarCode = $LASTEXITCODE
$ErrorActionPreference = 'Stop'
if ($jarOutput) { $jarOutput | ForEach-Object { Write-Host $_ } }
if ($jarCode -ne 0) { throw '打包失败' }
$size = (Get-Item $outJar).Length
Write-Host ("构建完成: {0} ({1:N0} bytes)" -f $outJar, $size)
