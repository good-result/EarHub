# 耳机中转站 · 电脑版（Windows）

手机版的桌面版，同样纯本地：不登录、不联网，直接通过 BLE 和耳机通信。

## 支持范围

| 机型 | 状态 |
| --- | --- |
| LEITEYRE StarJoy Ultra | 降噪 / 音效 / 编码 / 电量 / 固件 |
| ROSE CAMBRIAN（头戴） | 降噪 / 音效 / 编码 / 电量 / 固件 |
| ROSE CERAMICS-X | 暂不支持（该机走物奇 7033 私有通道，不带 FE 控制服务） |

电脑端只做了 BLE 通道。走 SPP 场景下的特殊需求（比如某些头戴把命令只放在 RFCOMM 上）在 Windows 上需要先进系统蓝牙设置里添加串口，暂未纳入。

## 跑起来

需要 Python 3.10+ 与 Windows 10/11 的蓝牙适配器。

```powershell
cd pc
python -m pip install -r requirements.txt
python earhub_pc.py
```

点「扫描」→ 在下拉里选中耳机 → 「连接」。连上后自动发一次整包查询（`FA 01` + 28 个字段），读到什么就显示什么，没读到的显示 `—`，不会用默认值顶替。

## 打包成 exe

双击 `pc/build_exe.bat`，产物在 `pc/dist/EarHubPC.exe`（单文件，自带 Python 运行时，约 40 MB）。

不想在本地装环境，也可以直接用 GitHub Actions：仓库 Actions 页跑 `build-pc-exe`，或在 `pc/` 下打个 tag（`pc-v1.0`）自动触发，产物在运行记录的 Artifacts 里。

## 说明

- 协议与手机版共用：帧格式 `DD | seq | len | payload | sum | AA`，回包带校验不带校验都认
- 机型判定只看具体型号词（`cambrian` / `ceramics`），不用品牌前缀，避免同品牌不同机型串味
- 降噪 wire 顺序按机型分开：TWS 是 降噪/正常/通透/风噪，头戴是 降噪/风噪/普通/通透
- 没有做手势、查找耳机、游戏模式等写操作，第一版只覆盖最常看的四项
