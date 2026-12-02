#pragma once
// 腳位對應原理圖 P1/P2 的網路名稱

constexpr int PIN_LED_PWM     = 4;   // LED_PWM   → U4 PT4115 DIM（R6 下拉）
constexpr int PIN_PD_PG       = 5;   // PD_PG     ← U2 CH224Q PG，開汲極，R3 上拉；低 = 12V 已到位
constexpr int PIN_FAN_EN      = 6;   // FAN_EN    → Q1 閘極（R8 / R9 下拉）
constexpr int PIN_MIST_PWM    = 7;   // MIST_PWM  → Q2 閘極（R12 / R13 下拉）— 絕不可長時間維持高電位
constexpr int PIN_PUMP_EN     = 15;  // PUMP_EN   → Q3 閘極（R16 / R17 下拉）
constexpr int PIN_WATER_DRV   = 1;   // WATER_DRV → R14 1k → 探針 A
constexpr int PIN_WATER_SENSE = 2;   // WATER_SENSE ← 探針 B（R15 100k / C14 100nF），ADC1
constexpr int PIN_I2C_SDA     = 8;   // I2C_SDA → J6 pin4 → AHT20
constexpr int PIN_I2C_SCL     = 18;  // I2C_SCL → J6 pin3 → AHT20

// LEDC 通道：Arduino-ESP32 2.x 每兩個通道共用一個計時器，不同頻率要用不同計時器
constexpr int CH_LED  = 0;  // timer 0
constexpr int CH_FAN  = 2;  // timer 1
constexpr int CH_MIST = 4;  // timer 2
constexpr int CH_PUMP = 6;  // timer 3

constexpr int PIN_BOOT_BTN    = 0;   // SW2 BOOT 鍵（內部上拉，按下 = 低），開機後可當一般按鍵
