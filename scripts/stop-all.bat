@echo off
cd /d "%~dp0.."
docker compose -p tongxing-dev stop
exit /b %errorlevel%
