@echo off
setlocal
title Stream TV - Painel de Consumo
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0dashboard.ps1" %*
