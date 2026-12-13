$ErrorActionPreference = 'Stop'

function Assert-NativeSuccess($operation) {
    if ($LASTEXITCODE -ne 0) { throw "$operation failed (exit $LASTEXITCODE)." }
}

$root = Split-Path -Parent $PSScriptRoot
$runtime = 'backend/target/stage06-synthetic-runtime'
$prototypeCommit = 'daed618c771807c2d51896226f9ced43f5cca4b9'
$oldPythonDir = $env:UV_PYTHON_INSTALL_DIR
$oldCacheDir = $env:UV_CACHE_DIR
Push-Location $root
try {
    $target = New-Item -ItemType Directory -Force $runtime
    $env:UV_PYTHON_INSTALL_DIR = Join-Path $target.FullName 'interpreters'
    $env:UV_CACHE_DIR = Join-Path $target.FullName 'uv-cache'

    # A missing object is expected after cloning only main. Windows PowerShell must reach the fetch branch.
    $prototypeType = cmd.exe /d /c "git cat-file -t $prototypeCommit 2>nul"
    if ($prototypeType -ne 'commit') {
        git fetch --no-tags origin refs/heads/feature/v2-ortools-prototype | Out-Host
        Assert-NativeSuccess 'Fetching the prototype branch from origin'
        $prototypeType = cmd.exe /d /c "git cat-file -t $prototypeCommit 2>nul"
        if ($prototypeType -ne 'commit') {
            throw 'Finding the pinned prototype failed. Use a complete clone of the original repository.'
        }
    }
    git -c core.autocrlf=false archive --format=tar "--output=$runtime/prototype.tar" $prototypeCommit scheduler-prototype docs/v2/reference/checkpoint_utf8.txt
    Assert-NativeSuccess 'Exporting the pinned Stage 05 prototype'
    tar -xf "$runtime/prototype.tar" -C $runtime
    Assert-NativeSuccess 'Extracting the pinned prototype'
    foreach ($patch in @('stage03b-model.patch', 'stage03c-hooks.patch')) {
        git -c core.autocrlf=false apply --unidiff-zero "--directory=$runtime" "scheduler-offline/$patch"
        Assert-NativeSuccess "Applying $patch"
    }

    uv venv --no-project --allow-existing --managed-python --python 3.14.0 "$runtime/venv" | Out-Host
    Assert-NativeSuccess 'Preparing CPython 3.14.0'
    $python = (Resolve-Path "$runtime/venv/Scripts/python.exe").Path
    uv pip sync --python $python --only-binary ':all:' "$runtime/scheduler-prototype/requirements-lock.txt" | Out-Host
    Assert-NativeSuccess 'Installing the locked Stage 05 wheels'
    $site = & $python -B -c "import sysconfig; print(sysconfig.get_paths()['purelib'])"
    Assert-NativeSuccess 'Resolving the venv site-packages directory'
    $source = (Resolve-Path "$runtime/scheduler-prototype/src").Path
    [IO.File]::WriteAllText((Join-Path $site 'hc_prototype.pth'), "$source`n", [Text.UTF8Encoding]::new($false))

    & $python -E -s -B -c "import sys, ortools, hc_sched; sys.exit(0 if sys.version_info[:3] == (3, 14, 0) and ortools.__version__ == '9.15.6755' else 1)"
    Assert-NativeSuccess 'Verifying the pinned Solver runtime'
    $python
} finally {
    Pop-Location
    $env:UV_PYTHON_INSTALL_DIR = $oldPythonDir
    $env:UV_CACHE_DIR = $oldCacheDir
}
