# 生成本地发布签名密钥（仅本机使用，不提交到仓库）。
# 密码可通过环境变量 ASHELL_KEYSTORE_PASSWORD 指定；未指定时随机生成，
# 并写入被 .gitignore 排除的 keystore.properties。
$ErrorActionPreference = 'Stop'
$keytool = 'C:\Program Files\Microsoft\jdk-21.0.8.9-hotspot\bin\keytool.exe'
$keystore = Join-Path $PSScriptRoot 'ashell-release.jks'
if (Test-Path -LiteralPath $keystore) {
    Write-Host "Keystore already exists: $keystore"
    exit 0
}
$password = $env:ASHELL_KEYSTORE_PASSWORD
if ([string]::IsNullOrEmpty($password)) {
    $bytes = New-Object byte[] 24
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $password = [Convert]::ToBase64String($bytes)
}
& $keytool -genkeypair -v -keystore $keystore -alias ashell -keyalg RSA -keysize 2048 -validity 10000 `
    -storepass $password -keypass $password `
    -dname 'CN=Ashell Local, OU=Personal, O=Personal, L=Local, ST=Local, C=CN'
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

@"
storeFile=ashell-release.jks
storePassword=$password
keyAlias=ashell
keyPassword=$password
"@ | Set-Content -LiteralPath (Join-Path $PSScriptRoot 'keystore.properties') -Encoding UTF8
Write-Host "Created $keystore and keystore.properties (gitignored)"
