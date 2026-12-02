---
name: "Botanical Control"
description: "Crisp botanical hardware interface for home smart planters with precision numeric readouts and calm light surfaces."
---

## Overview

Botanical Control is a calm, precision-focused mobile design system for managing a home desktop smart planter (**龜背芋生態缸**). It pairs crisp, airy botanical light surfaces with forest moss green primary actions, warm sunlight amber for grow-light controls, and clear sky-blue indicators for water level and pump telemetry. The aesthetic follows a **Precision Hardware** approach: clean `1px` borders, `12px` card radii, `8px` inner control radii, minimal shadows, and tabular monospace readouts so users can adjust LED brightness, fan intensity, and water pump output with confidence.

## Colors

The palette derives from deep forest moss (`#1F6E43`) and warm sunlight amber (`#D97707`) on a soft botanical off-white surface (`#F7FAF4`). Hardware channels use distinct semantic accents paired with accessible text tones: warm amber for LED lighting, sage-moss for airflow/fan, and clear sky blue for water level and pump controls.

```yaml
colors:
  accent-led: "#D97707"
  accent-led-container: "#FFEDE3"
  on-accent-led-container: "#6E3900"
  accent-water: "#0369A1"
  accent-water-container: "#E0F2FE"
  on-accent-water-container: "#075985"
  light:
    primary: "#00552E"
    on-primary: "#FFFFFF"
    primary-container: "#1F6E43"
    on-primary-container: "#9FEDB7"
    secondary: "#486550"
    on-secondary: "#FFFFFF"
    secondary-container: "#C8E8CE"
    on-secondary-container: "#4D6954"
    tertiary: "#713B00"
    on-tertiary: "#FFFFFF"
    tertiary-container: "#944F00"
    on-tertiary-container: "#FFD4B5"
    error: "#BA1A1A"
    on-error: "#FFFFFF"
    error-container: "#FFDAD6"
    on-error-container: "#93000A"
    background: "#F7FAF4"
    on-background: "#181D19"
    surface: "#F7FAF4"
    surface-dim: "#D7DBD5"
    surface-bright: "#F7FAF4"
    surface-container-lowest: "#FFFFFF"
    surface-container-low: "#F1F5EE"
    surface-container: "#EBEFE9"
    surface-container-high: "#E6E9E3"
    surface-container-highest: "#E0E4DD"
    on-surface: "#181D19"
    surface-variant: "#DBE5DA"
    on-surface-variant: "#404941"
    outline: "#707A70"
    outline-variant: "#BFC9BF"
    inverse-surface: "#2D312D"
    inverse-on-surface: "#EEF2EB"
    inverse-primary: "#8AD7A3"
  dark:
    primary: "#8AD7A3"
    on-primary: "#00391D"
    primary-container: "#1F6E43"
    on-primary-container: "#9FEDB7"
    secondary: "#AFCEB5"
    on-secondary: "#1B3624"
    secondary-container: "#314D3A"
    on-secondary-container: "#9EBDA4"
    tertiary: "#FFB77D"
    on-tertiary: "#4D2600"
    tertiary-container: "#944F00"
    on-tertiary-container: "#FFD4B5"
    error: "#FFB4AB"
    on-error: "#690005"
    error-container: "#93000A"
    on-error-container: "#FFDAD6"
    background: "#101411"
    on-background: "#E0E4DD"
    surface: "#101411"
    surface-dim: "#101411"
    surface-bright: "#363A36"
    surface-container-lowest: "#0B0F0C"
    surface-container-low: "#181D19"
    surface-container: "#1C211D"
    surface-container-high: "#272B27"
    surface-container-highest: "#313632"
    on-surface: "#E0E4DD"
    surface-variant: "#404941"
    on-surface-variant: "#BFC9BF"
    outline: "#89938A"
    outline-variant: "#404941"
    inverse-surface: "#E0E4DD"
    inverse-on-surface: "#2D312D"
    inverse-primary: "#1C6C41"
```

## Typography

**Hubot Sans** anchors headings and device titles with crisp grotesque geometry, **Commissioner** handles Traditional Chinese and English UI labels cleanly at small mobile sizes, and **Fragment Mono** renders all percentages, water levels, and schedule timestamps with tabular precision.

```yaml
typography:
  display-lg:
    fontFamily: "Hubot Sans"
    fontSize: 40px
    fontWeight: 700
    lineHeight: 44px
    letterSpacing: -0.5px
  display-lg-mobile:
    fontFamily: "Hubot Sans"
    fontSize: 28px
    fontWeight: 700
    lineHeight: 34px
    letterSpacing: -0.25px
  headline-lg:
    fontFamily: "Hubot Sans"
    fontSize: 24px
    fontWeight: 600
    lineHeight: 30px
    letterSpacing: -0.2px
  headline-md:
    fontFamily: "Hubot Sans"
    fontSize: 20px
    fontWeight: 600
    lineHeight: 26px
    letterSpacing: -0.1px
  title-md:
    fontFamily: "Commissioner"
    fontSize: 16px
    fontWeight: 600
    lineHeight: 22px
    letterSpacing: 0px
  body-md:
    fontFamily: "Commissioner"
    fontSize: 14px
    fontWeight: 400
    lineHeight: 20px
    letterSpacing: 0px
  label-lg:
    fontFamily: "Commissioner"
    fontSize: 14px
    fontWeight: 600
    lineHeight: 18px
    letterSpacing: 0.1px
  label-sm:
    fontFamily: "Commissioner"
    fontSize: 12px
    fontWeight: 500
    lineHeight: 16px
    letterSpacing: 0.2px
  mono-lg:
    fontFamily: "Fragment Mono"
    fontSize: 24px
    fontWeight: 400
    lineHeight: 28px
    letterSpacing: -0.3px
  mono-md:
    fontFamily: "Fragment Mono"
    fontSize: 15px
    fontWeight: 400
    lineHeight: 20px
    letterSpacing: 0px
  mono-sm:
    fontFamily: "Fragment Mono"
    fontSize: 12px
    fontWeight: 400
    lineHeight: 16px
    letterSpacing: 0px
```

## Layout & Spacing

Designed mobile-first for `390px` viewports with a single-column fluid grid, `16px` horizontal page margins, and `16px` vertical gaps between hardware control cards. Cards use `16px`–`20px` internal padding to maintain an airy, uncluttered rhythm.

```yaml
spacing:
  gutter-xs: 4px
  gutter-sm: 8px
  gutter-md: 12px
  gutter-lg: 16px
  gutter-xl: 20px
  section: 24px
  page-margin: 16px
```

## Elevation & Depth

Hierarchy relies on **Low-contrast outlines** and **Tonal layers** rather than heavy drop shadows. Elevated cards sit on `surface-container-lowest` (`#FFFFFF`) against the `surface` (`#F7FAF4`) canvas, framed by crisp `1px` `outline-variant` (`#BFC9BF`) borders and subtle `0 1px 2px` ambient tinting.

## Shapes

Precision hardware geometry: outer cards use `12px` (`md`) corners, nested buttons, steppers, and slider tracks use `8px` (`DEFAULT`) corners, and status pills or toggle thumbs use `9999px` (`full`).

```yaml
rounded:
  sm: 4px
  DEFAULT: 8px
  md: 12px
  lg: 16px
  full: 9999px
```

## Motion & Micro-interaction

Interactions feel immediate and tactile. Slider adjustments and stepper taps respond within `100ms`, while toggle switches and tab transitions settle cleanly in `180ms` with ease-out deceleration.

```yaml
motion:
  state-change:
    duration: 100ms
    delay: 0ms
    timingFunction: ease-out
  surface-enter:
    duration: 180ms
    delay: 0ms
    timingFunction: cubic-bezier(0.2, 0, 0, 1)
  surface-exit:
    duration: 140ms
    delay: 0ms
    timingFunction: cubic-bezier(0.3, 0, 1, 1)
```

## Voice & Content Strategy

- **Tone of voice:** Calm, clear, and practical. Concise Traditional Chinese labels paired with standard hardware units (`%`, `0–100`, `24h` time).
- **Terminology:** Consistently use `LED 植物燈` (LED brightness 0–100%), `循環風扇` (Fan intensity 0–100), `水位偵測` (Water level detection), and `抽水馬達` (Water pump 0–100%).
- **Numbers & units:** Always format numeric telemetry with `tabular-nums` (`Fragment Mono`), e.g. `60%`, `55`, `54%`, `20%`, `07:00 – 19:00`.

## Components

Component implementations live as individual HTML sticker sheet files in
`components/`. Each file contains the canonical, styled HTML components with
`<!-- COMPONENT: name -->` comment markers. Read each file before use.

- **Button** → `@components/button.html` — `button-primary`, `button-icon`, `button-with-icon`
- **Card** → `@components/card.html` — `card-elevated`, `card-action`, `card-interactive`, `card-interactive-2`
- **Slider** → `@components/slider.html` — `slider-continuous`, `slider-discrete`, `slider-range`
- **Toggle** → `@components/toggle.html` — `toggle-standard`, `toggle-label`, `toggle-description`
