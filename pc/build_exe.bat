@echo off
REM 在 Windows 上把电脑版打成单个 exe
cd /d "%~dp0"
python -m pip install -r requirements.txt pyinstaller pillow
python -c "from PIL import Image; Image.open('../app/src/main/res/mipmap-xxxhdpi/ic_launcher.png').save('app.ico', sizes=[(16,16),(32,32),(48,48),(64,64),(128,128),(256,256)])"
pyinstaller --noconfirm --onefile --windowed --name EarHubPC ^
  --icon app.ico --collect-all customtkinter earhub_pc.py
echo.
echo 完成：dist\EarHubPC.exe
pause
