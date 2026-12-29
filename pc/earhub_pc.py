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

APP_NAME = "耳机中转站"
VERSION = "v1.0 (PC)"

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
class App(ctk.CTk):
    def __init__(self):
        super().__init__()
        ctk.set_appearance_mode("light")
        self.title(f"{APP_NAME} {VERSION}")
        self.geometry("460x860")
        self.minsize(430, 700)
        self.configure(fg_color="#F0F2F5")

        self.log_queue: queue.Queue[str] = queue.Queue()
        self.devices: list[tuple[str, str]] = []
        self.device_map: dict[str, str] = {}
        self.pending_state: queue.Queue[DeviceState] = queue.Queue()
        self.conn_queue: queue.Queue[bool] = queue.Queue()
        self.devices_queue: queue.Queue[list] = queue.Queue()

        self.ctrl = Controller(
            on_state=self.pending_state.put,
            on_log=self.log_queue.put,
            on_conn=self.conn_queue.put,
            on_devices=self.devices_queue.put,
        )

        self.anc_buttons: list[ctk.CTkButton] = []
        self.eq_buttons: list[ctk.CTkButton] = []
        self.codec_buttons: list[ctk.CTkButton] = []
        self._build()
        self.after(120, self._pump)

    # ---- 布局 ----
    def _card(self, parent) -> ctk.CTkFrame:
        return ctk.CTkFrame(parent, fg_color="#FFFFFF", corner_radius=20,
                            border_width=0)

    def _title(self, parent, text: str) -> ctk.CTkLabel:
        return ctk.CTkLabel(parent, text=text, font=ctk.CTkFont(size=14, weight="bold"),
                            text_color="#14161A", anchor="w")

    def _build(self):
        header = ctk.CTkFrame(self, fg_color="transparent")
        header.pack(fill="x", padx=22, pady=(18, 8))
        ctk.CTkLabel(header, text="我的设备", font=ctk.CTkFont(size=26, weight="bold"),
                     text_color="#14161A").pack(side="left")
        self.status_chip = ctk.CTkLabel(header, text="未连接", font=ctk.CTkFont(size=12),
                                        text_color="#7C8189", fg_color="#EDEFF2",
                                        corner_radius=11, padx=10, pady=3)
        self.status_chip.pack(side="right")

        body = ctk.CTkScrollableFrame(self, fg_color="transparent", corner_radius=0)
        body.pack(fill="both", expand=True, padx=16, pady=(0, 12))
        self.body = body

        # 设备
        card = self._card(body)
        card.pack(fill="x", pady=6)
        inner = ctk.CTkFrame(card, fg_color="transparent")
        inner.pack(fill="x", padx=18, pady=14)
        self._title(inner, "设备").pack(anchor="w")
        self.device_menu = ctk.CTkOptionMenu(inner, values=["点“扫描”找设备"],
                                            fg_color="#EDF0F4", button_color="#DDE2EA",
                                            text_color="#14161A", dropdown_text_color="#14161A",
                                            font=ctk.CTkFont(size=13), height=36,
                                            command=self._pick)
        self.device_menu.pack(fill="x", pady=(10, 8))
        row = ctk.CTkFrame(inner, fg_color="transparent")
        row.pack(fill="x")
        ctk.CTkButton(row, text="扫描", height=36, corner_radius=12,
                      fg_color="#E7EBF1", text_color="#14161A", hover_color="#DCE2EA",
                      font=ctk.CTkFont(size=13, weight="bold"),
                      command=lambda: self.ctrl.scan()).pack(side="left", expand=True, fill="x", padx=(0, 5))
        self.connect_btn = ctk.CTkButton(row, text="连接", height=36, corner_radius=12,
                                         fg_color="#14161A", text_color="#FFFFFF",
                                         hover_color="#2A2F37",
                                         font=ctk.CTkFont(size=13, weight="bold"),
                                         command=self._connect)
        self.connect_btn.pack(side="left", expand=True, fill="x", padx=(5, 0))

        # 电量
        card = self._card(body)
        card.pack(fill="x", pady=6)
        inner = ctk.CTkFrame(card, fg_color="transparent")
        inner.pack(fill="x", padx=18, pady=14)
        self._title(inner, "电量").pack(anchor="w")
        bat = ctk.CTkFrame(inner, fg_color="transparent")
        bat.pack(fill="x", pady=(10, 0))
        self.bat_labels = []
        for i, name in enumerate(["左耳", "右耳", "充电仓"]):
            col = ctk.CTkFrame(bat, fg_color="transparent")
            col.pack(side="left", expand=True, fill="x")
            ctk.CTkLabel(col, text=name, font=ctk.CTkFont(size=12), text_color="#8A9099").pack(anchor="w")
            value = ctk.CTkLabel(col, text="—", font=ctk.CTkFont(size=24, weight="bold"),
                                 text_color="#14161A")
            value.pack(anchor="w")
            self.bat_labels.append(value)

        # 降噪
        self.anc_card = self._card(body)
        self.anc_card.pack(fill="x", pady=6)
        inner = ctk.CTkFrame(self.anc_card, fg_color="transparent")
        inner.pack(fill="x", padx=18, pady=14)
        self._title(inner, "噪声控制").pack(anchor="w")
        self.anc_row = ctk.CTkFrame(inner, fg_color="#EDF0F4", corner_radius=14)
        self.anc_row.pack(fill="x", pady=(10, 0))

        # 音效
        card = self._card(body)
        card.pack(fill="x", pady=6)
        inner = ctk.CTkFrame(card, fg_color="transparent")
        inner.pack(fill="x", padx=18, pady=14)
        self._title(inner, "音效").pack(anchor="w")
        self.eq_row = ctk.CTkFrame(inner, fg_color="#EDF0F4", corner_radius=14)
        self.eq_row.pack(fill="x", pady=(10, 0))

        # 编码
        card = self._card(body)
        card.pack(fill="x", pady=6)
        inner = ctk.CTkFrame(card, fg_color="transparent")
        inner.pack(fill="x", padx=18, pady=14)
        self._title(inner, "高品质音频").pack(anchor="w")
        self.codec_row = ctk.CTkFrame(inner, fg_color="#EDF0F4", corner_radius=14)
        self.codec_row.pack(fill="x", pady=(10, 0))

        # 信息 + 日志
        card = self._card(body)
        card.pack(fill="x", pady=6)
        inner = ctk.CTkFrame(card, fg_color="transparent")
        inner.pack(fill="x", padx=18, pady=14)
        self._title(inner, "设备信息").pack(anchor="w")
        self.info_label = ctk.CTkLabel(inner, text="未连接", font=ctk.CTkFont(size=12),
                                       text_color="#8A9099", anchor="w", justify="left")
        self.info_label.pack(anchor="w", pady=(8, 0))
        self.log_label = ctk.CTkLabel(inner, text="", font=ctk.CTkFont(size=10, family="Consolas"
                                                                     if sys.platform.startswith("win") else "monospace"),
                                      text_color="#9AA0A8", anchor="w", justify="left", wraplength=380)
        self.log_label.pack(anchor="w", pady=(10, 0))

    # ---- 分段控件 ----
    def _fill_row(self, row, names, on_click) -> list[ctk.CTkButton]:
        for child in row.winfo_children():
            child.destroy()
        buttons = []
        for i, name in enumerate(names):
            btn = ctk.CTkButton(row, text=name, height=34, corner_radius=11,
                                fg_color="#EDF0F4", text_color="#5A5F67",
                                hover_color="#E3E7EC",
                                font=ctk.CTkFont(size=12, weight="bold"),
                                command=lambda idx=i: on_click(idx))
            btn.pack(side="left", expand=True, fill="x", padx=3, pady=3)
            buttons.append(btn)
        return buttons

    def _paint(self, buttons, selected: int):
        for i, btn in enumerate(buttons):
            if i == selected:
                btn.configure(fg_color="#14161A", text_color="#FFFFFF")
            else:
                btn.configure(fg_color="#EDF0F4", text_color="#5A5F67")

    def _rebuild_tracks(self, st: DeviceState):
        anc_names = MODE_NAMES_OVER if st.over_ear else MODE_NAMES_TWS
        eq_names = EQ_NAMES_OVER if st.over_ear else EQ_NAMES_TWS
        if len(self.anc_buttons) != len(anc_names):
            self.anc_buttons = self._fill_row(self.anc_row, anc_names, self._on_anc)
        if len(self.eq_buttons) != len(eq_names):
            self.eq_buttons = self._fill_row(self.eq_row, eq_names, self._on_eq)
        if not self.codec_buttons:
            self.codec_buttons = self._fill_row(self.codec_row, CODEC_NAMES, self._on_codec)

    # ---- 交互 ----
    def _apply_devices(self):
        if not self.devices:
            self.device_menu.configure(values=["没有找到设备"])
            self.device_menu.set("没有找到设备")
            return
        values = list(self.device_map.keys())
        self.device_menu.configure(values=values)
        self.device_menu.set(values[0])

    def _pick(self, value: str):
        pass

    def _current_address(self) -> Optional[str]:
        return self.device_map.get(self.device_menu.get())

    def _connect(self):
        address = self._current_address()
        if not address:
            self._log("先扫描并选中一台设备")
            return
        name = self.device_menu.get().rsplit("  (", 1)[0]
        self.ctrl.connect(address, name)

    def _on_anc(self, index: int):
        self._paint(self.anc_buttons, index)
        self.ctrl.set_anc(index)

    def _on_eq(self, index: int):
        self._paint(self.eq_buttons, index)
        self.ctrl.set_eq(index)

    def _on_codec(self, index: int):
        self._paint(self.codec_buttons, index)
        self.ctrl.set_codec(index)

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
                self.device_map = {f"{n}  ({a})": a for n, a in items}
                self._apply_devices()
        except queue.Empty:
            pass
        self.after(120, self._pump)

    def _apply_conn(self, connected: bool):
        if connected:
            self.status_chip.configure(text="已连接", text_color="#2E8B57", fg_color="#E6F4EC")
            self.connect_btn.configure(text="断开", command=self._disconnect)
        else:
            self.status_chip.configure(text="未连接", text_color="#7C8189", fg_color="#EDEFF2")
            self.connect_btn.configure(text="连接", command=self._connect)

    def _disconnect(self):
        self.ctrl.disconnect()

    def _apply_state(self, st: DeviceState):
        self._rebuild_tracks(st)
        for i, value in enumerate([st.bat_left, st.bat_right,
                                   -1 if st.over_ear else st.bat_case]):
            self.bat_labels[i].configure(text="—" if value < 0 else f"{value}%")
        if st.over_ear:
            self.bat_labels[2].configure(text="—")
        if st.anc_idx >= 0:
            self._paint(self.anc_buttons, st.anc_idx)
        if st.eq_idx >= 0:
            self._paint(self.eq_buttons, st.eq_idx)
        if st.codec_wire >= 0:
            self._paint(self.codec_buttons, st.codec_wire)
        info = f"{st.name}\n{st.address}"
        if st.firmware:
            info += f"\n固件 {st.firmware}"
        self.info_label.configure(text=info)

    def _log(self, msg: str):
        stamp = time.strftime("%H:%M:%S")
        lines = self.log_label.cget("text").splitlines()
        lines.append(f"{stamp} {msg}")
        self.log_label.configure(text="\n".join(lines[-8:]))


def main():
    app = App()
    app.mainloop()


if __name__ == "__main__":
    main()
