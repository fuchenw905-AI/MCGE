@echo off
REM MCGE 一键构建：产出 dist\ 下两个可直接使用的 jar
REM 前置：JDK 21、Gradle 8.10.2、可访问 Maven 仓库
setlocal
cd /d "%~dp0"

echo == 注入共享密钥 ==
if "%MCGE_SECRET%"=="" (
  for /f %%i in ('python -c "import secrets;print(secrets.token_hex(24))"') do set MCGE_SECRET=%%i
  echo （未提供 MCGE_SECRET，已自动生成随机密钥）
)
python tools\inject_secret.py "%MCGE_SECRET%"

if not exist dist mkdir dist

echo == 1/2 服务端插件 ==
pushd MCGE-Server
call gradle --no-daemon clean build dist || goto :fail
popd

echo == 2/2 客户端模组 ==
pushd MCGE-Client
call gradle --no-daemon clean build dist || goto :fail
popd

echo.
echo == 产物 ==
dir dist
echo.
echo 部署：
echo   dist\MCGE-2.0.0.jar          -^> 服务端 plugins\
echo   dist\mcge-attest-1.0.0.jar   -^> 分发客户端 .minecraft\mods\
echo   PacketEvents 2.11.0 Spigot 版 -^> 服务端 plugins\（前置）
goto :eof

:fail
echo 构建失败，请看上方报错；若属 API 签名差异，对照 MCGE_实机联调清单.md 调整
exit /b 1
