# TITAN ENGINE Windows

Самостоятельная Windows x64-версия TITAN ENGINE для Windows 10 и Windows 11.
Android-проект не изменяется и собирается независимо.

## Требования

- Windows 10 версии 1809 или новее, либо Windows 11;
- Windows x64;
- .NET 8 Desktop Runtime или self-contained публикация;
- для USB-режима: установленный ADB и разрешение отладки по USB.

## Сборка

```powershell
dotnet publish .\TitanEngine.Windows\TitanEngine.Windows.csproj -c Release -r win-x64
```

Результат: `TitanEngine.Windows\bin\Release\net8.0-windows10.0.17763.0\win-x64\publish\`.

Проект использует локальный перенос Android Titan Engine: нормализацию кадров,
распознавание тел и теней свечей, тренд, импульс, поддержку/сопротивление,
поглощение, последовательный анализ и детерминированный BUY/SELL.
