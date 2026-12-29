# -*- coding: utf-8 -*-
"""耳机中转站 · 电脑版（Windows）

纯本地运行，不联网、不登录。通过 BLE 直接和耳机通信，功能与手机版对齐：
降噪、音效、音频编码、电量、固件信息。

支持的机型（GATT 里带 000000fe 控制服务的都能用）：
  - LEITEYRE StarJoy Ultra（TWS）
  - ROSE CAMBRIAN（头戴）

ROSE CERAMICS-X 走物奇 7033 私有通道，暂不在此版本支持。
"""

from __future__ import annotations

import asyncio
import ctypes
import os
import queue
import sys
import threading
import time
import tkinter as tk
from dataclasses import dataclass, field
from typing import Callable, Optional

import customtkinter as ctk
from bleak import BleakClient, BleakScanner
from bleak.backends.device import BLEDevice
from PIL import Image


def resource_path(name: str) -> str:
    """打包后资源在 _MEIPASS，源码运行则在脚本目录。"""
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(base, name)

APP_NAME = "耳机中转站"
VERSION = "v1.0 (PC)"

# 思源黑体（Noto Sans CJK SC），SIL OFL 1.1 开源授权，可商用、可嵌入、可再分发。
FONT_FAMILY = "Noto Sans CJK SC"
FONT_FILES = ("NotoSansCJKsc-Regular.otf", "NotoSansCJKsc-Bold.otf")


def load_fonts():
    """运行时把打包内置的思源黑体加载进系统字体表（进程级，不改用户系统）。"""
    if not sys.platform.startswith("win"):
        return
    try:
        gdi32 = ctypes.WinDLL("gdi32")
        gdi32.AddFontResourceW.restype = ctypes.c_int
        for name in FONT_FILES:
            path = resource_path(os.path.join("fonts", name))
            if os.path.exists(path):
                gdi32.AddFontResourceW(path)
    except Exception:
        pass

# ---------- 协议常量 ----------
SERVICE_FE = "000000fe-0000-1000-8000-00805f9b34fb"
CH_WRITE = "000000f1-0000-1000-8000-00805f9b34fb"
CH_NOTIFY = "000000f2-0000-1000-8000-00805f9b34fb"

# getInfo 整包查询：FA 01 + 这串字段，一次问全所有状态
GET_INFO_CODES = [0x07, 0x08, 0x09, 0x0C, 0x0D, 0x0E, 0x12, 0x2A, 0x2B, 0x2C, 0x2D,
                  0x2E, 0x2F, 0x31, 0x32, 0x33, 0x36, 0x37, 0x38, 0x39, 0x3A, 0x3B,
                  0x3C, 0x3D, 0x3F, 0x45, 0x46, 0x49]

MODE_NAMES_TWS = ["降噪", "正常", "通透", "风噪"]
MODE_NAMES_OVER = ["降噪", "风噪", "普通", "通透"]
ANC_WIRE_TWS = [1, 2, 3, 4]
ANC_WIRE_CERAMICS = [1, 4, 2, 3]

EQ_NAMES_TWS = ["清爽通透", "均衡自然", "增强低频", "澎湃低频"]
EQ_DISP_TWS = ["清爽\n通透", "均衡\n自然", "增强\n低频", "澎湃\n低频"]
EQ_WIRE_TWS = [3, 0, 1, 2]
EQ_NAMES_OVER = ["POP", "HIFI", "ROCK"]
EQ_WIRE_OVER = [1, 0, 2]

CODEC_NAMES = ["AAC", "LDAC", "LHDC", "LC3"]
PROMPT_NAMES = ["关", "1", "2", "3", "4", "5"]


# ---------- 帧编解码 ----------
def build_frame(head: int, seq: int, payload: bytes) -> bytes:
    """head | seq | len | payload | sum(前 len+3 字节低 8 位) | AA"""
    body = bytes([head, seq & 0xFF, len(payload)]) + payload
    return body + bytes([sum(body) & 0xFF, 0xAA])


def extract_blocks(buf: bytearray) -> list[bytes]:
    """流式拆帧：帧头 FF/DD/F8，长度分段，AA 结尾；回包带不带校验都认。

    已消费的字节会从 buf 里清掉。
    """
    blocks: list[bytes] = []
    data = bytes(buf)
    start = consumed = 0
    while start < len(data):
        head = data[start]
        if head in (0xFF, 0xDD, 0xF8):
            frame = _split_one(data, start)
            if frame is not None:
                total, body_end = frame
                pos = start + 2
                while pos < body_end:
                    length = data[pos]
                    nxt = pos + 1 + length
                    if length == 0 or nxt > body_end:
                        break
                    blocks.append(data[pos + 1:nxt])
                    pos = nxt
                consumed = total
                start = total
                continue
            if _frame_pending(data, start):
                consumed = start
                break
        start += 1
    if consumed > 0:
        del buf[:consumed]
    return blocks


def _split_one(data: bytes, start: int) -> Optional[tuple[int, int]]:
    pos = start + 2
    while True:
        if pos >= len(data):
            return None
        length = data[pos]
        if length == 0:
            return None
        body_end = pos + 1 + length
        if body_end >= len(data):
            return None
        if data[body_end] == 0xAA:
            return body_end + 1, body_end
        if body_end + 1 < len(data) and data[body_end + 1] == 0xAA:
            total_sum = sum(data[start + 2:body_end]) & 0xFF
            full_sum = (total_sum + data[start] + data[start + 1]) & 0xFF
            got = data[body_end]
            if got in (total_sum, full_sum):
                return body_end + 2, body_end
            return None
        pos = body_end


def _frame_pending(data: bytes, start: int) -> bool:
    """长度声明还没收全，等下一包；长度非法则不是帧头。"""
    pos = start + 2
    while True:
        if pos >= len(data):
            return True
        length = data[pos]
        if length == 0:
            return False
        body_end = pos + 1 + length
        if body_end >= len(data):
            return True
        pos = body_end


def battery_level(raw: int) -> int:
    """电量字节带 0x80 标志位，去掉后超过 100 视为无效。"""
    value = raw & 0x7F
    return value if value <= 100 else -1


# ---------- 机型 ----------
def is_over_ear(name: str) -> bool:
    """只看具体型号词，不用品牌前缀判断。"""
    return "cambrian" in (name or "").lower()


def is_ceramics(name: str) -> bool:
    n = (name or "").lower()
    return "ceramics" in n or "ceramic-x" in n


@dataclass
class DeviceState:
    name: str = ""
    address: str = ""
    firmware: str = ""
    over_ear: bool = False
    bat_left: int = -1
    bat_right: int = -1
    bat_case: int = -1
    anc_idx: int = -1
    eq_idx: int = -1
    codec_wire: int = -1
    prompt_idx: int = -1


class Controller:
    """持有 BLE 连接与协议收发，全部在独立 asyncio 线程里跑。"""

    def __init__(self, on_state: Callable[[DeviceState], None], on_log: Callable[[str], None],
                 on_conn: Callable[[bool], None], on_devices: Callable[[list], None]):
        self.on_state = on_state
        self.on_log = on_log
        self.on_conn = on_conn
        self.on_devices = on_devices

        self.loop = asyncio.new_event_loop()
        self.thread = threading.Thread(target=self.loop.run_forever, daemon=True)
        self.thread.start()

        self.client: Optional[BleakClient] = None
        self.state = DeviceState()
        self.buf = bytearray()
        self.seq = 1
        self.connected = False

    # ---- 线程桥 ----
    def _submit(self, coro):
        return asyncio.run_coroutine_threadsafe(coro, self.loop)

    # ---- 扫描 ----
    def scan(self, seconds: float = 6.0):
        self._submit(self._scan(seconds))

    async def _scan(self, seconds: float):
        self.on_log(f"扫描 BLE 设备 {seconds:.0f} 秒…")
        try:
            found = await BleakScanner.discover(timeout=seconds, return_adv=True)
        except Exception as exc:  # noqa: BLE001
            self.on_log(f"扫描失败：{exc}")
            return
        items = []
        for device, adv in found.values():
            name = device.name or (adv.local_name or "")
            # 只列名字里带 roselink 体系型号的设备，避免一堆无关设备
            if not name:
                continue
            items.append((name, device.address))
        items.sort(key=lambda x: x[0].lower())
        self.on_log(f"扫到 {len(items)} 台可识别设备")
        self.on_devices(items)

    # ---- 连接 ----
    def connect(self, address: str, name: str, timeout: float = 15.0):
        self._submit(self._connect(address, name, timeout))

    async def _connect(self, address: str, name: str, timeout: float):
        await self.disconnect_async()
        self.state = DeviceState(name=name, address=address,
                                 over_ear=is_over_ear(name))
        self.buf.clear()
        self.seq = 1
        self.on_log(f"连接 {name}（{address}）…")
        try:
            client = BleakClient(address, timeout=timeout,
                                 disconnected_callback=self._on_disconnected)
            await client.connect()
        except Exception as exc:  # noqa: BLE001
            self.on_log(f"连接失败：{exc}")
            return

        services = client.services
        has_fe = any(str(s.uuid).lower().startswith(SERVICE_FE[:8]) for s in services)
        if not has_fe:
            self.on_log("这台没有 FE 控制服务，不是本 App 能控制的机型")
            await client.disconnect()
            return

        self.client = client
        self.connected = True
        self.on_conn(True)
        self.on_log("已连接，开始读状态")

        try:
            await client.start_notify(CH_NOTIFY, self._on_notify)
        except Exception as exc:  # noqa: BLE001
            self.on_log(f"订阅通知失败：{exc}")

        await asyncio.sleep(0.6)
        await self.request_all()

    def _on_disconnected(self, _client):
        self.connected = False
        self.client = None
        self.on_log("连接已断开")
        self.on_conn(False)

    def disconnect(self):
        self._submit(self.disconnect_async())

    async def disconnect_async(self):
        client = self.client
        self.client = None
        self.connected = False
        if client is not None:
            try:
                await client.disconnect()
            except Exception:  # noqa: BLE001
                pass

    # ---- 收发 ----
    def _on_notify(self, _char, data: bytearray):
        self.buf.extend(data)
        for block in extract_blocks(self.buf):
            self._handle_block(bytes(block))

    async def _write(self, payload: bytes, desc: str):
        client = self.client
        if client is None:
            self.on_log("未连接，命令未发送")
            return
        frame = build_frame(0xDD, self.seq, payload)
        self.seq = (self.seq + 1) & 0xFF
        try:
            await client.write_gatt_char(CH_WRITE, frame, response=False)
            self.on_log(f"{desc}  {frame.hex(' ').upper()}")
        except Exception as exc:  # noqa: BLE001
            self.on_log(f"发送失败（{desc}）：{exc}")

    def request_all(self):
        self._submit(self._write(bytes([0xFA, 0x01] + GET_INFO_CODES), "整包查询状态"))

    # ---- 命令 ----
    def _anc_table(self) -> tuple[list[str], list[int]]:
        if self.state.over_ear:
            return MODE_NAMES_OVER, ANC_WIRE_CERAMICS
        return MODE_NAMES_TWS, ANC_WIRE_TWS

    def _eq_table(self) -> tuple[list[str], list[int]]:
        if self.state.over_ear:
            return EQ_NAMES_OVER, EQ_WIRE_OVER
        return EQ_NAMES_TWS, EQ_WIRE_TWS

    def set_anc(self, index: int):
        _names, wires = self._anc_table()
        if not 0 <= index < len(wires):
            return
        self._submit(self._write(bytes([0x09, wires[index]]), f"降噪 → {_names[index]}"))

    def set_eq(self, index: int):
        names, wires = self._eq_table()
        if not 0 <= index < len(wires):
            return
        self._submit(self._write(bytes([0x2A, wires[index]]), f"音效 → {names[index]}"))

    def set_codec(self, wire: int):
        self._submit(self._write(bytes([0x2B, wire & 0xFF]),
                                 f"编码 → {CODEC_NAMES[wire] if wire < len(CODEC_NAMES) else wire}"))

    # ---- 回包解析 ----
    def _handle_block(self, data: bytes):
        if not data:
            return
        cmd = data[0]
        if cmd == 0xFE:
            return  # ACK，不是状态
        st = self.state
        if cmd == 0x09 and len(data) >= 2:
            wire = data[1]
            _names, wires = self._anc_table()
            st.anc_idx = wires.index(wire) if wire in wires else -1
            self._emit(f"耳机确认降噪 wire={wire}")
        elif cmd == 0x2A and len(data) >= 2:
            wire = data[1]
            _names, wires = self._eq_table()
            st.eq_idx = wires.index(wire) if wire in wires else -1
            self._emit(f"耳机确认音效 wire={wire}")
        elif cmd == 0x2B and len(data) >= 2:
            st.codec_wire = data[1] if data[1] <= 6 else -1
            self._emit(f"耳机确认编码 wire={data[1]}")
        elif cmd == 0x2E and len(data) >= 2:
            st.prompt_idx = data[1] if data[1] <= 5 else -1
        elif cmd == 0x0C and len(data) >= 2:
            if st.over_ear:
                left = battery_level(data[-1])
                right, box = left, -1
            else:
                left = battery_level(data[1])
                right = battery_level(data[2]) if len(data) > 2 else left
                box = battery_level(data[3]) if len(data) > 3 else -1
            if left < 0 or right < 0:
                self._emit("电量回包超出范围，已忽略")
                return
            st.bat_left, st.bat_right = left, right
            if not st.over_ear:
                st.bat_case = box
            self._emit(f"电量 L={left} R={right}" + ("" if st.over_ear else f" 仓={box}"))
        elif cmd == 0x0D:
            text = "".join(chr(b) for b in data[1:] if 32 <= b < 127).strip(" .")
            if text:
                st.firmware = text
                self._emit(f"固件 {text}")
        self.on_state(st)

    def _emit(self, msg: str):
        self.on_log(msg)


# ---------- 界面 ----------
class SegmentBar(ctk.CTkFrame):
    """一行 N 格分段条（与手机版一致）：选中块贴满轨道内高、大圆角、细白描边。"""

    def __init__(self, parent, names: list[str], on_click: Callable[[int], None], height: int = 40):
        super().__init__(parent, fg_color="#E7EAF0", corner_radius=14)
        self.on_click = on_click
        self.count = len(names)
        self.buttons: list[ctk.CTkButton] = []
        self.selected = -1
        self.grid_rowconfigure(0, weight=1)
        for i, name in enumerate(names):
            btn = ctk.CTkButton(self, text=name, fg_color="#E7EAF0",
                                hover_color="#E3E6EC", text_color="#828892",
                                font=ctk.CTkFont(family=FONT_FAMILY, size=12, weight="bold"),
                                corner_radius=11, height=height - 4,
                                border_width=0,
                                command=lambda idx=i: self.select(idx))
            btn.grid(row=0, column=i, sticky="nsew", padx=2, pady=2)
            self.grid_columnconfigure(i, weight=1, uniform="seg")
            self.buttons.append(btn)

    def select(self, idx: int, silent: bool = False):
        if idx < 0 or idx >= self.count:
            return
        self.selected = idx
        for i, btn in enumerate(self.buttons):
            if i == idx:
                btn.configure(fg_color="#FFFFFF", hover_color="#FFFFFF",
                              text_color="#14161A", border_width=1,
                              border_color="#DCE1E8")
            else:
                btn.configure(fg_color="#E7EAF0", hover_color="#E3E6EC",
                              text_color="#828892", border_width=0)
        if not silent:
            self.on_click(idx)


class App(ctk.CTk):
    def __init__(self):
        load_fonts()
        super().__init__()
        ctk.set_appearance_mode("light")
        self.title(APP_NAME)
        self.geometry("400x840")
        screen_h = self.winfo_screenheight()
        if screen_h and screen_h < 900:
            self.geometry(f"400x{screen_h - 70}")
        self.minsize(360, 640)
        self.configure(fg_color="#EDF0F4")

        self.log_queue: queue.Queue[str] = queue.Queue()
        self.devices: list[tuple[str, str]] = []
        self.pending_state: queue.Queue[DeviceState] = queue.Queue()
        self.conn_queue: queue.Queue[bool] = queue.Queue()
        self.devices_queue: queue.Queue[list] = queue.Queue()

        self.ctrl = Controller(
            on_state=self.pending_state.put,
            on_log=self.log_queue.put,
            on_conn=self.conn_queue.put,
            on_devices=self.devices_queue.put,
        )

        self.conn_addr: Optional[str] = None
        self.conn_ok = False
        self.hero_cache: dict = {}
        self.dev_cards: dict[str, ctk.CTkLabel] = {}
        self.anc_bar: Optional[SegmentBar] = None
        self.eq_bar: Optional[SegmentBar] = None
        self.codec_btns: list[ctk.CTkButton] = []
        self.current_device: Optional[tuple[str, str]] = None

        self._build()
        self.after(120, self._pump)

    # ---- 背景与卡片 ----
    def _paint_bg(self, _event=None):
        canvas = self.bg
        canvas.delete("all")
        w, h = canvas.winfo_width(), canvas.winfo_height()
        if w < 2 or h < 2:
            return
        top, bottom = (0xF5, 0xF7, 0xFA), (0xDE, 0xE3, 0xEB)
        steps = 60
        for i in range(steps):
            t = i / (steps - 1)
            r = int(top[0] + (bottom[0] - top[0]) * t)
            g = int(top[1] + (bottom[1] - top[1]) * t)
            b = int(top[2] + (bottom[2] - top[2]) * t)
            color = f"#{r:02x}{g:02x}{b:02x}"
            y0 = h * i // steps
            y1 = h * (i + 1) // steps + 1
            canvas.create_rectangle(0, y0, w, y1, fill=color, outline=color)

    def _card(self, parent) -> ctk.CTkFrame:
        return ctk.CTkFrame(parent, fg_color="#FFFFFF", corner_radius=22,
                            border_width=0)

    def _title(self, parent, text: str) -> ctk.CTkLabel:
        return ctk.CTkLabel(parent, text=text, font=ctk.CTkFont(family=FONT_FAMILY, size=14, weight="bold"),
                            text_color="#14161A", anchor="w")

    # ---- 布局 ----
    def _build(self):
        # 渐变背景（与手机版一致：#F5F7FA → #DEE3EB）
        self.bg = tk.Canvas(self, highlightthickness=0, bd=0)
        self.bg.place(x=0, y=0, relwidth=1, relheight=1)
        self.bg.bind("<Configure>", self._paint_bg)

        self.home = self._scroll_page()
        self.ctrl_page = self._scroll_page()
        self.settings = self._scroll_page()
        self._build_home()
        self._build_ctrl()
        self._build_settings()
        self._show("home")

    def _scroll_page(self) -> ctk.CTkScrollableFrame:
        return ctk.CTkScrollableFrame(self, fg_color="transparent", corner_radius=0,
                                      scrollbar_button_color="#C6CCD6",
                                      scrollbar_button_hover_color="#B3BAC6")

    def _page_bar(self, parent, back_command=None) -> ctk.CTkFrame:
        bar = ctk.CTkFrame(parent, fg_color="transparent")
        bar.pack(fill="x", padx=10, pady=(14, 8))
        if back_command is not None:
            btn = ctk.CTkButton(bar, text="←", width=38, height=38, corner_radius=19,
                                fg_color="#FFFFFF", hover_color="#EFF1F5",
                                text_color="#3A3F46",
                                font=ctk.CTkFont(family=FONT_FAMILY, size=18, weight="bold"),
                                command=back_command)
            btn.pack(side="left")
        return bar

    def _show(self, page: str):
        for f in (self.home, self.ctrl_page, self.settings):
            f.pack_forget()
        {"home": self.home, "ctrl": self.ctrl_page, "settings": self.settings}[page].pack(
            fill="both", expand=True)

    def _build_home(self):
        p = self.home
        header = ctk.CTkFrame(p, fg_color="transparent")
        header.pack(fill="x", padx=16, pady=(18, 8))
        ctk.CTkLabel(header, text="我的设备", font=ctk.CTkFont(family=FONT_FAMILY, size=24, weight="bold"),
                     text_color="#14161A").pack(side="left")
        ctk.CTkButton(header, text="⚙", width=38, height=38, corner_radius=19,
                      fg_color="#FFFFFF", hover_color="#EFF1F5",
                      text_color="#3A3F46", font=ctk.CTkFont(family=FONT_FAMILY, size=20),
                      command=lambda: self._show("settings")).pack(side="right")
        ctk.CTkLabel(p, text="已保存的耳机", font=ctk.CTkFont(family=FONT_FAMILY, size=13),
                     text_color="#8A9099").pack(anchor="w", padx=20, pady=(6, 8))
        self.dev_list = ctk.CTkFrame(p, fg_color="transparent")
        self.dev_list.pack(fill="x", padx=16)
        self.add_btn = ctk.CTkButton(p, text="添加设备", height=46, corner_radius=23,
                                     fg_color="#14161A", hover_color="#2A2F37",
                                     text_color="#FFFFFF",
                                     font=ctk.CTkFont(family=FONT_FAMILY, size=14, weight="bold"),
                                     command=self._scan)
        self.add_btn.pack(side="bottom", fill="x", padx=16, pady=(8, 16))
        self._apply_devices()

    def _build_ctrl(self):
        p = self.ctrl_page
        bar = self._page_bar(p, back_command=lambda: self._show("home"))
        self.ctrl_name = ctk.CTkLabel(bar, text="", font=ctk.CTkFont(family=FONT_FAMILY, size=16, weight="bold"),
                                      text_color="#14161A")
        self.ctrl_name.pack(side="left", padx=(10, 0))
        self.ctrl_chip = ctk.CTkLabel(bar, text="未连接", font=ctk.CTkFont(family=FONT_FAMILY, size=12),
                                      text_color="#7C8189", fg_color="#EDEFF2",
                                      corner_radius=11, padx=12, pady=4)
        self.ctrl_chip.pack(side="right", pady=2)

        # 头图（居中，无阴影）
        self.hero_label = ctk.CTkLabel(p, text="")
        self.hero_label.pack(anchor="center", pady=(10, 4))

        # 电量
        card = self._card(p)
        card.pack(fill="x", padx=16, pady=8)
        inner = ctk.CTkFrame(card, fg_color="transparent")
        inner.pack(fill="x", padx=18, pady=14)
        bat = ctk.CTkFrame(inner, fg_color="transparent")
        bat.pack(fill="x")
        self.bat_labels: list[ctk.CTkLabel] = []
        for name in ["左耳L", "右耳R", "充电仓"]:
            col = ctk.CTkFrame(bat, fg_color="transparent")
            col.pack(side="left", expand=True, fill="x")
            ctk.CTkLabel(col, text=name, font=ctk.CTkFont(family=FONT_FAMILY, size=12),
                         text_color="#8A9099").pack(anchor="w")
            value = ctk.CTkLabel(col, text="—", font=ctk.CTkFont(family=FONT_FAMILY, size=26, weight="bold"),
                                 text_color="#14161A")
            value.pack(anchor="w", pady=(2, 0))
            self.bat_labels.append(value)

        # 连接 / 断开
        self.conn_btn = ctk.CTkButton(p, text="连接", height=40, width=200, corner_radius=20,
                                      fg_color="#FFFFFF", hover_color="#F2F4F8",
                                      text_color="#14161A", border_width=1,
                                      border_color="#DCE1E8",
                                      font=ctk.CTkFont(family=FONT_FAMILY, size=13, weight="bold"),
                                      command=self._toggle_cur)
        self.conn_btn.pack(anchor="center", pady=(2, 6))

        # 噪声控制
        card = self._card(p)
        card.pack(fill="x", padx=16, pady=8)
        inner = ctk.CTkFrame(card, fg_color="transparent")
        inner.pack(fill="x", padx=18, pady=14)
        self._title(inner, "噪声控制").pack(anchor="w")
        self.anc_host = inner
        self.anc_bar = SegmentBar(inner, MODE_NAMES_TWS, self._on_anc)
        self.anc_bar.pack(fill="x", pady=(12, 2))

        # 音效调节
        card = self._card(p)
        card.pack(fill="x", padx=16, pady=8)
        inner = ctk.CTkFrame(card, fg_color="transparent")
        inner.pack(fill="x", padx=18, pady=14)
        self._title(inner, "音效调节").pack(anchor="w")
        self.eq_host = inner
        self.eq_bar = SegmentBar(inner, EQ_DISP_TWS, self._on_eq, height=52)
        self.eq_bar.pack(fill="x", pady=(12, 2))

        # 高品质音频（窄按钮）
        card = self._card(p)
        card.pack(fill="x", padx=16, pady=8)
        inner = ctk.CTkFrame(card, fg_color="transparent")
        inner.pack(fill="x", padx=18, pady=14)
        self._title(inner, "高品质音频").pack(anchor="w")
        codec_row = ctk.CTkFrame(inner, fg_color="transparent")
        codec_row.pack(fill="x", pady=(12, 0))
        for i, name in enumerate(CODEC_NAMES):
            btn = ctk.CTkButton(codec_row, text=name, width=70, height=32, corner_radius=16,
                                fg_color="#EDF0F4", hover_color="#E6EAF0",
                                text_color="#5A6068",
                                font=ctk.CTkFont(family=FONT_FAMILY, size=12, weight="bold"),
                                command=lambda idx=i: self._on_codec(idx))
            btn.pack(side="left", padx=(0, 10))
            self.codec_btns.append(btn)
        self.codec_now = ctk.CTkLabel(inner, text="", font=ctk.CTkFont(family=FONT_FAMILY, size=12),
                                      text_color="#9AA0A8", anchor="w")
        self.codec_now.pack(anchor="w", pady=(10, 0))

        # 诊断日志
        card = self._card(p)
        card.pack(fill="x", padx=16, pady=(8, 14))
        inner = ctk.CTkFrame(card, fg_color="transparent")
        inner.pack(fill="x", padx=18, pady=14)
        self._title(inner, "诊断日志").pack(anchor="w")
        self.log_label = ctk.CTkLabel(inner, text="", font=ctk.CTkFont(family=FONT_FAMILY, size=10),
                                      text_color="#9AA0A8", anchor="w", justify="left",
                                      wraplength=320)
        self.log_label.pack(anchor="w", pady=(8, 0))

    def _build_settings(self):
        p = self.settings
        bar = self._page_bar(p, back_command=lambda: self._show("home"))
        ctk.CTkLabel(bar, text="设置", font=ctk.CTkFont(family=FONT_FAMILY, size=16, weight="bold"),
                     text_color="#14161A").pack(side="left", padx=(10, 0))
        card = self._card(p)
        card.pack(fill="x", padx=16, pady=8)
        inner = ctk.CTkFrame(card, fg_color="transparent")
        inner.pack(fill="x", padx=18, pady=14)
        self._title(inner, "诊断日志").pack(anchor="w")
        self.settings_log = ctk.CTkLabel(inner, text="", font=ctk.CTkFont(family=FONT_FAMILY, size=10),
                                         text_color="#9AA0A8", anchor="w", justify="left",
                                         wraplength=320)
        self.settings_log.pack(anchor="w", pady=(8, 0))

    # ---- 设备卡 ----
    def _hero_key(self, name: str) -> str:
        n = name.lower()
        if "cambrian" in n:
            return "cambrian"
        if "ceramics" in n or "ceramic-x" in n:
            return "ceramics"
        return "case"

    def _hero_image(self, key: str, height: int):
        cache_key = (key, height)
        if cache_key not in self.hero_cache:
            path = resource_path(f"hero_{key}.png")
            if not os.path.exists(path):
                return None
            pil = Image.open(path)
            width = max(1, int(pil.width * height / pil.height))
            self.hero_cache[cache_key] = ctk.CTkImage(light_image=pil, size=(width, height))
        return self.hero_cache[cache_key]

    def _device_card(self, name: str, addr: str):
        key = self._hero_key(name)
        card = self._card(self.dev_list)
        inner = ctk.CTkFrame(card, fg_color="transparent")
        inner.pack(fill="x", padx=18, pady=14)
        clickable = [card, inner]
        top = ctk.CTkFrame(inner, fg_color="transparent")
        top.pack(fill="x")
        nlab = ctk.CTkLabel(top, text=name, font=ctk.CTkFont(family=FONT_FAMILY, size=15, weight="bold"),
                            text_color="#14161A")
        nlab.pack(side="left")
        chip = ctk.CTkLabel(top, text="点击连接", font=ctk.CTkFont(family=FONT_FAMILY, size=12),
                            text_color="#7C8189", fg_color="#EDEFF2",
                            corner_radius=11, padx=12, pady=3)
        chip.pack(side="right")
        hero = self._hero_image(key, 118)
        if hero is not None:
            hlab = ctk.CTkLabel(inner, image=hero, text="")
            hlab.pack(anchor="center", pady=(8, 0))
            clickable.append(hlab)
        clickable += [nlab, chip]
        for w in clickable:
            w.bind("<Button-1>", lambda _e, a=addr, n=name: self._open_device(a, n))
            try:
                w.configure(cursor="hand2")
            except Exception:
                pass
        return card, chip

    def _apply_devices(self):
        for w in self.dev_list.winfo_children():
            w.destroy()
        self.dev_cards = {}
        self.add_btn.configure(text="添加设备", state="normal")
        if not self.devices:
            empty = ctk.CTkFrame(self.dev_list, fg_color="transparent")
            empty.pack(fill="x", pady=(20, 6))
            ctk.CTkLabel(empty, text="还没有设备", font=ctk.CTkFont(family=FONT_FAMILY, size=13),
                         text_color="#9AA0A8").pack()
            ctk.CTkLabel(empty, text="点下方「添加设备」找耳机", font=ctk.CTkFont(family=FONT_FAMILY, size=12),
                         text_color="#B4BAC3").pack(pady=(4, 0))
            return
        for name, addr in self.devices:
            card, chip = self._device_card(name, addr)
            card.pack(fill="x", pady=4)
            self.dev_cards[addr] = chip
        self._refresh_cards()

    def _refresh_cards(self):
        for addr, chip in self.dev_cards.items():
            if self.conn_ok and self.conn_addr == addr:
                chip.configure(text="已连接", text_color="#2E8B57", fg_color="#E6F4EC")
            elif self.conn_addr == addr:
                chip.configure(text="连接中…", text_color="#7C8189", fg_color="#EDEFF2")
            else:
                chip.configure(text="点击连接", text_color="#7C8189", fg_color="#EDEFF2")

    def _open_device(self, addr: str, name: str):
        self.current_device = (addr, name)
        self.ctrl_name.configure(text=name)
        self._show("ctrl")
        if self.conn_ok and self.conn_addr == addr:
            return
        self.conn_addr = addr
        self.conn_ok = False
        self._refresh_cards()
        self.ctrl.connect(addr, name)

    def _toggle_cur(self):
        if not self.current_device:
            return
        addr, name = self.current_device
        if self.conn_ok and self.conn_addr == addr:
            self.ctrl.disconnect()
            return
        self.conn_addr = addr
        self.conn_ok = False
        self._refresh_cards()
        self.ctrl.connect(addr, name)

    # ---- 交互 ----
    def _scan(self):
        self.add_btn.configure(text="扫描中…", state="disabled")
        self.ctrl.scan()

    def _on_anc(self, index: int):
        self.ctrl.set_anc(index)

    def _on_eq(self, index: int):
        self.ctrl.set_eq(index)

    def _on_codec(self, index: int):
        self.ctrl.set_codec(index)

    def _rebuild_tracks(self, st: DeviceState):
        anc_names = MODE_NAMES_OVER if st.over_ear else MODE_NAMES_TWS
        eq_names = EQ_NAMES_OVER if st.over_ear else EQ_DISP_TWS
        if self.anc_bar is None or self.anc_bar.count != len(anc_names):
            if self.anc_bar is not None:
                self.anc_bar.destroy()
            self.anc_bar = SegmentBar(self.anc_host, anc_names, self._on_anc)
            self.anc_bar.pack(fill="x", pady=(12, 2))
        if self.eq_bar is None or self.eq_bar.count != len(eq_names):
            if self.eq_bar is not None:
                self.eq_bar.destroy()
            self.eq_bar = SegmentBar(self.eq_host, eq_names, self._on_eq, height=52)
            self.eq_bar.pack(fill="x", pady=(12, 2))

    # ---- 刷新 ----
    def _pump(self):
        try:
            while True:
                msg = self.log_queue.get_nowait()
                self._log(msg)
        except queue.Empty:
            pass
        try:
            while True:
                connected = self.conn_queue.get_nowait()
                self._apply_conn(connected)
        except queue.Empty:
            pass
        try:
            while True:
                st = self.pending_state.get_nowait()
                self._apply_state(st)
        except queue.Empty:
            pass
        try:
            while True:
                items = self.devices_queue.get_nowait()
                self.devices = items
                self._apply_devices()
        except queue.Empty:
            pass
        self.after(120, self._pump)

    def _apply_conn(self, connected: bool):
        self.conn_ok = connected
        if connected:
            self.ctrl_chip.configure(text="已连接", text_color="#2E8B57", fg_color="#E6F4EC")
            self.conn_btn.configure(text="断开当前耳机")
        else:
            self.ctrl_chip.configure(text="未连接", text_color="#7C8189", fg_color="#EDEFF2")
            self.conn_btn.configure(text="连接")
        self._refresh_cards()

    def _apply_state(self, st: DeviceState):
        self._rebuild_tracks(st)
        # 控制页头图
        key = self._hero_key(st.name)
        hero = self._hero_image(key, 240)
        if hero is not None:
            self.hero_label.configure(image=hero, text="")
        else:
            self.hero_label.configure(image=None, text="")
        for i, value in enumerate([st.bat_left, st.bat_right,
                                   -1 if st.over_ear else st.bat_case]):
            self.bat_labels[i].configure(text="—" if value < 0 else f"{value}%")
        if st.over_ear:
            self.bat_labels[2].configure(text="—")
        if st.anc_idx >= 0 and self.anc_bar is not None:
            self.anc_bar.select(st.anc_idx, silent=True)
        if st.eq_idx >= 0 and self.eq_bar is not None:
            self.eq_bar.select(st.eq_idx, silent=True)
        if st.codec_wire >= 0:
            for i, btn in enumerate(self.codec_btns):
                if i == st.codec_wire:
                    btn.configure(fg_color="#FFFFFF", hover_color="#FFFFFF",
                                  text_color="#14161A", border_width=1,
                                  border_color="#DCE1E8")
                else:
                    btn.configure(fg_color="#EDF0F4", hover_color="#E6EAF0",
                                  text_color="#5A6068", border_width=0)
            self.codec_now.configure(text=f"当前：{CODEC_NAMES[st.codec_wire]}（耳机回包）")

    def _log(self, msg: str):
        stamp = time.strftime("%H:%M:%S")
        for label in (self.log_label, self.settings_log):
            lines = label.cget("text").splitlines()
            lines.append(f"{stamp} {msg}")
            label.configure(text="\n".join(lines[-8:]))


def main():
    app = App()
    app.mainloop()


if __name__ == "__main__":
    main()
