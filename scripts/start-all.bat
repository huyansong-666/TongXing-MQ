@echo off
cd /d "%~dp0.."
docker compose -p tongxing-dev up -d --build
exit /b %errorlevel%
