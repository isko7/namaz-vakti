# Crée la clé qui signe l'appli Android (à faire une seule fois, sous Windows, sans rien installer).
# La clé et son mot de passe restent sur cet ordinateur : garde le dossier « Namaz Vakti - clé Android » en lieu sûr.
# Sans cette clé, impossible de publier une mise à jour : il faudrait désinstaller l'appli sur chaque téléphone.
$ErrorActionPreference = "Stop"
$dossier = Join-Path ([Environment]::GetFolderPath("MyDocuments")) "Namaz Vakti - clé Android"
$fichier = Join-Path $dossier "cle.pfx"
$note = Join-Path $dossier "mot-de-passe.txt"

if (Test-Path $fichier) {
    Write-Host "La clé existe déjà, elle est réutilisée." -ForegroundColor Yellow
    $motDePasse = (Get-Content $note -Raw).Trim()
} else {
    New-Item -ItemType Directory -Force $dossier | Out-Null
    $octets = New-Object byte[] 24
    $hasard = [Security.Cryptography.RandomNumberGenerator]::Create()
    $hasard.GetBytes($octets)
    $motDePasse = -join ($octets | ForEach-Object { $_.ToString("x2") })
    Set-Content -Path $note -Value $motDePasse
    $certificat = New-SelfSignedCertificate -Subject "CN=Namaz Vakti" -Type Custom -KeyAlgorithm RSA -KeyLength 4096 -HashAlgorithm SHA256 `
        -KeyExportPolicy Exportable -KeyUsage DigitalSignature -NotAfter (Get-Date).AddYears(50) -CertStoreLocation Cert:\CurrentUser\My
    Export-PfxCertificate -Cert $certificat -FilePath $fichier -Password (ConvertTo-SecureString $motDePasse -AsPlainText -Force) | Out-Null
    Remove-Item "Cert:\CurrentUser\My\$($certificat.Thumbprint)" -DeleteKey
}

$lu = New-Object Security.Cryptography.X509Certificates.X509Certificate2($fichier, $motDePasse)
$sha = [Security.Cryptography.SHA256]::Create().ComputeHash($lu.RawData)
$empreinte = ($sha | ForEach-Object { $_.ToString("X2") }) -join ":"

Write-Host ""
Write-Host "Ouvre : https://github.com/isko7/namaz-vakti/settings/secrets/actions/new" -ForegroundColor Cyan
Write-Host ""
Set-Clipboard ([Convert]::ToBase64String([IO.File]::ReadAllBytes($fichier)))
Write-Host "1. La clé est copiée. Nom du secret : ANDROID_KEYSTORE. Colle (Ctrl+V) dans « Secret », puis « Add secret »."
Read-Host "   Ensuite, appuie sur Entrée ici" | Out-Null
Set-Clipboard $motDePasse
Write-Host "2. Le mot de passe est copié. Nouveau secret, nom : ANDROID_KEYSTORE_PASSWORD. Colle, puis « Add secret »."
Read-Host "   Ensuite, appuie sur Entrée ici" | Out-Null
Set-Clipboard $empreinte
Write-Host "3. L'empreinte est copiée. Elle n'est pas secrète : colle-la dans la discussion." -ForegroundColor Green
Write-Host "   $empreinte"
Write-Host ""
Write-Host "Garde une copie de ce dossier (clé USB par exemple) : $dossier" -ForegroundColor Yellow
