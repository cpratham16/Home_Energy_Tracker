# Use the actual Compose identity configuration with an isolated network and no host data mounts.
$env:KC_MYSQL_PASSWORD = [guid]::NewGuid().ToString('N')
$env:KC_MYSQL_ROOT_PASSWORD = [guid]::NewGuid().ToString('N')
$env:KC_ADMIN_PASSWORD = [guid]::NewGuid().ToString('N')
$config = docker compose --env-file .env.example --profile mqtt config --format json | ConvertFrom-Json
if ($LASTEXITCODE) { throw 'Invalid Compose configuration' }
$identity = $config.services.keycloak
$store = $config.services.'keycloak-db'
$networkName = 'het-check-' + [guid]::NewGuid().ToString('N')
$identityNetwork = docker network create $networkName
if ($LASTEXITCODE -or $identityNetwork -notmatch '^[0-9a-f]{64}$') { throw 'Cannot create isolated identity network' }
$env:MYSQL_PASSWORD = $store.environment.MYSQL_PASSWORD
$appRootPassword = $env:MYSQL_ROOT_PASSWORD
$env:MYSQL_ROOT_PASSWORD = $store.environment.MYSQL_ROOT_PASSWORD
$identityDb = docker run --rm -d --network $networkName --network-alias keycloak-db `
    -e MYSQL_PASSWORD -e MYSQL_ROOT_PASSWORD -e "MYSQL_USER=$($store.environment.MYSQL_USER)" `
    -e "MYSQL_DATABASE=$($store.environment.MYSQL_DATABASE)" `
    --health-cmd 'mysqladmin ping -h 127.0.0.1 --silent' --health-interval 3s --health-retries 40 $store.image
if ($LASTEXITCODE) { throw 'Cannot start disposable Keycloak database' }
$containers += $identityDb
$env:MYSQL_PASSWORD = $null
$env:MYSQL_ROOT_PASSWORD = $appRootPassword
$env:KC_DB_PASSWORD = $identity.environment.KC_DB_PASSWORD
$identityOptions = @('--network', $networkName, '-e', "KC_DB=$($identity.environment.KC_DB)",
    '-e', "KC_DB_URL=$($identity.environment.KC_DB_URL)", '-e', "KC_DB_USERNAME=$($identity.environment.KC_DB_USERNAME)",
    '-e', 'KC_DB_PASSWORD')
$identityImage = $identity.image
$appDatabaseImage = $config.services.mysql.image
