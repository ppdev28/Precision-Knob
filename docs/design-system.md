# Sistema de diseño

Código en `ui/theme/` y `ui/components/`. Estilo oscuro por defecto; la disposición parte de `screenshoots/screenshoot_UI.png`.

## Color
Definidos en `ui/theme/Color.kt` y asignados en `Theme.kt`. Los acentos salen de un solo tono: azul acero (*steel blue*, `#4682B4`, ~207°), aclarado en el tema oscuro y oscurecido en el claro; no hay verdes. Los fondos y superficies del tema oscuro se mantienen casi negros y neutros; solo los bordes y el texto secundario llevan un matiz azulado.

| Token (oscuro) | Valor | Uso |
|---|---|---|
| background | `#070908` | fondo de pantalla |
| surfaceContainer (`BottomBarDark`) | `#1E1F1F` | barra de navegación inferior |
| surface | `#161818` | tarjetas, centro del dial, botones del dial |
| surfaceVariant | `#181616` | pista de interruptores apagados, notas |
| outline | `#3F4B57` | bordes, arco inactivo |
| onSurface / onSurfaceVariant | `#FFFFFF` / `#B8C5D1` | texto |
| primary / secondary | `#9CC1E0` | arco del dial, botones, logo, interruptores |
| primaryContainer / secondaryContainer | `#2B4560` | destino seleccionado de la barra inferior |

Tema claro en `Color.kt` con el mismo tono (primary `#2F6590`). El brillo (glow) se usa solo en el arco activo y el knob. Los interruptores usan `appSwitchColors()`. El icono de la app usa fondo `#9CC1E0` y trazo `#0A1A29`.

## Popup de volumen (override)
`override/VolumePopup`: píldora vertical de 64×300dp dibujada con `Canvas` (overlay de accesibilidad, táctil); desplegada muestra tres columnas de 52dp. Tres estilos en `PopupStyle`: *Steel accent* (panel oscuro y relleno azul acero), *Dark* (relleno gris claro) y *Light* (panel claro y relleno azul acero oscuro); usan los colores de `Color.kt`. El selector de estilo está desactivado en la app: se muestra siempre *Steel accent*.

## Espaciado y formas
- Rejilla de 8dp: `Spacing.xs 4 / s 8 / m 16 / l 24 / xl 32`; objetivo táctil mínimo 48dp.
- Radios: small 8, medium 16, large 24, pill.

## Tipografía
Material 3 con fuente por defecto. Estilos propios: `DialValueStyle` (72sp) y `DialUnitStyle` (28sp). Pendiente: DM Sans.

## Componentes
`AppTopBar`, `RotaryDial` (con `DialHaptics`), `QuickControls` y `EqCurve` (admite una curva de referencia punteada); los deslizadores son el `Slider` de Material 3. `UpdateDialog` es un `AlertDialog` con notas, progreso y errores. La pantalla EQ Correction agrupa cada función en una card redondeada con borde (`EqCard`): Headphones y Anti-EQ. Anti-EQ incluye un selector desplegable de 1–10 bandas y etiquetas de frecuencia pulsables: abren un `AlertDialog` con campo numérico en Hz, rango visible (20–20000) y validación antes de aplicar. Cada deslizador anuncia la banda y su frecuencia para accesibilidad. Las filas de Settings usan `ListItem` estándar de Material 3.
