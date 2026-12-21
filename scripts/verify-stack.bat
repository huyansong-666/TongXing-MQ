@echo off
setlocal
cd /d "%~dp0.." || exit /b 1
if not exist scripts\verify-stack.py exit /b 1
set "PYTHONUTF8=1"
set "PYTHONUNBUFFERED=1"
set "COMPOSE_PROGRESS=plain"
echo Checking Docker and building tongxing-dev. Initial downloads may take a while.
echo Progress log: %CD%\stack-local.log
python -X utf8 scripts/verify-stack.py >stack-local.log 2>&1
set "result=%errorlevel%"
if not "%result%"=="0" goto failed
echo STACK_PASS - http://127.0.0.1:18080/
goto done
:failed
echo Verification stopped. See stack-local.log for details.
powershell.exe -NoProfile -Command "Get-Content -LiteralPath 'stack-local.log' -Encoding UTF8 -Tail 16"
:done
pause
exit /b %result%
