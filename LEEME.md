# Saulet Pi Controller

<img src="docs/logo.png" width="128" alt="Logo de Saulet Pi Controller">

App Android para controlar tus Raspberry Pi (Pi 400, Pi 3 B+ y Pi 3 A+) desde el móvil, estés donde estés.

- **Estado**: CPU por núcleo, temperatura, RAM, swap, disco, tiempo encendida, IPs, servicios y avisos de bajo voltaje o calor.
- **Acciones**: botones para reiniciar, apagar o lanzar tus propios scripts (los defines tú en la Pi).
- **Archivos**: navegar por las carpetas, descargar al móvil, subir desde el móvil, crear carpetas y borrar.
- **Buscador**: encuentra tus Pi por Wi‑Fi (misma red) o por Bluetooth y las añade con un código de 6 cifras, sin escribir el token.
- **Personalizable desde el móvil**: ocultas lo que no quieras ver, por separado en cada Pi.

```
 Móvil (app)  ──Tailscale (cifrado)──>  Pi: agente en el puerto 8765
```

## 1. Tailscale (en las Pi y en el móvil)

Tailscale crea una red privada cifrada entre tus aparatos. Así no hace falta abrir puertos en el router.

1. Crea una cuenta gratis en tailscale.com.
2. En **cada Pi**:
   ```bash
   curl -fsSL https://tailscale.com/install.sh | sh
   sudo tailscale up
   ```
   Abre el enlace que sale y entra con tu cuenta.
3. En el **móvil**: instala la app Tailscale desde Google Play y entra con la misma cuenta.

Cada Pi tiene ahora una dirección `100.x.y.z` y un nombre (por ejemplo `pi400`). Puedes verlos con `tailscale ip -4` o en la app de Tailscale.

## 2. Agente en cada Pi

Copia la carpeta `pi-agent` a la Pi (con `scp`, un pendrive...) y ejecuta:

```bash
cd pi-agent
chmod +x install.sh
sudo ./install.sh
```

Al terminar, el instalador te muestra el **código de emparejado** (6 cifras), las direcciones, el puerto y el token. Puedes volver a verlos cuando quieras con:

```bash
saulet-pi-info
```

- No instala nada de pip: solo usa Python 3, que ya viene en Raspberry Pi OS. Así va bien también en la Pi 3 A+ de 512 MB.
- Arranca solo con la Pi (servicio `saulet-pi`).
- Acepta conexiones por Tailscale y desde la red de casa (Wi‑Fi o cable). Desde internet no responde, salvo por Tailscale. Si solo quieres Tailscale, pon `"allow_lan": false` en la configuración.
- En la red de casa la conexión no va cifrada (por Tailscale sí). Si alguien desconocido usa tu Wi‑Fi, desactiva `allow_lan`.
- Contesta a las búsquedas de la app en la red de casa (puerto UDP 8766) y, si la Pi tiene Bluetooth, emite una señal con su nombre y direcciones. Ninguna de las dos lleva el token.
- Si alguien prueba códigos de emparejado al azar, la Pi se bloquea 10 minutos tras 5 fallos.
- Si no quieres la señal Bluetooth: `sudo ./install.sh --sin-bluetooth`.
- Cada Pi tiene su propio token.

Comandos útiles:

```bash
systemctl status saulet-pi             # ¿está en marcha?
journalctl -u saulet-pi -n 50          # últimos mensajes
sudo nano /opt/saulet-pi/config.json   # editar acciones, carpeta, servicios
sudo systemctl restart saulet-pi       # aplicar cambios
sudo ./uninstall.sh                    # quitarlo
```

### Poner tus propias acciones

En `/opt/saulet-pi/config.json`, dentro de `"actions"`:

```json
{
  "id": "luces-on",
  "label": "Encender las luces LED",
  "group": "Luces",
  "command": "python3 /home/pi/leds/encender.py",
  "timeout": 30,
  "confirm": false
}
```

- `command` se ejecuta con tu usuario. Solo se pueden lanzar las acciones de este archivo: la app no puede mandar comandos libres.
- `confirm: true` hace que la app pregunte antes de ejecutar.
- `background: true` es para comandos que no deben esperar respuesta, como reiniciar o apagar.
- `"services": ["ssh", "tailscaled", "mi-servicio"]` muestra si esos servicios están en marcha en la pestaña Estado.
- `files_root` es la carpeta que ves en Archivos. Por defecto es tu carpeta personal, y no se puede salir de ella.

## 3. Conseguir el APK

No he podido compilarlo aquí, así que tienes dos caminos:

**A) Con GitHub, sin instalar nada (recomendado)**

1. Crea un repositorio en GitHub (puede ser privado) y sube todo el contenido de esta carpeta, incluida `.github`.
2. Entra en la pestaña **Actions**. La compilación arranca sola; si no, entra en «Compilar APK de Saulet Pi Controller» y pulsa **Run workflow**.
3. Cuando termine (unos 5 minutos), abre la ejecución y descarga **SauletPiController-apk** (viene en un zip con `SauletPiController.apk` dentro).

**B) Con Android Studio**

Abre la carpeta `android-app` en Android Studio, espera a que sincronice, conecta el móvil con depuración USB y pulsa ▶.

### Instalar el APK en el móvil

Pasa `SauletPiController.apk` al móvil y ábrelo. Android pedirá permiso para «instalar apps de origen desconocido» desde el gestor de archivos o el navegador: acéptalo.

> El APK de GitHub va firmado con una clave de pruebas que cambia en cada compilación. Para instalar una versión nueva, desinstala antes la anterior.

## 4. Usar la app

**Con el buscador (lo más fácil, estando en casa):**

1. Pulsa la **lupa** de arriba. La app busca a la vez por Wi‑Fi y por Bluetooth. La primera vez te pide permiso para el Bluetooth.
2. Toca la Pi que aparezca y escribe su **código de 6 cifras**.
3. La app guarda la dirección de Tailscale (para fuera de casa) y la de casa, y usa la que responda.

**A mano:** pulsa **Añadir Pi** y escribe la dirección (`100.x.y.z` o `pi400`), la de casa si quieres, el puerto (`8765`) y el token. Pulsa **Probar conexión** y luego **Guardar**.

Fuera de casa, recuerda tener Tailscale activado en el móvil.

En la lista ves cada Pi con un punto verde si responde, y su CPU, temperatura y RAM. Tócala para abrir las pestañas Estado, Acciones y Archivos. Si la mantienes pulsada, puedes editarla o quitarla.

## 5. Personalizar lo que se ve

Puedes ocultar cosas desde el propio móvil, por separado en cada Pi. Entra en una Pi y pulsa el **lápiz** de arriba, o mantén pulsada su tarjeta en la lista y elige **Personalizar**. Puedes apagar:

- **Pestañas** enteras: Estado, Acciones o Archivos. Siempre queda al menos una.
- Lo que se ve en la **tarjeta de la lista**: dirección, CPU, temperatura, memoria, tiempo encendida y avisos.
- Cada dato de la **pestaña Estado**: CPU, núcleos, temperatura, memoria, swap, disco, modelo, sistema, IPs…
- **Servicios** y **botones de acciones** sueltos. Para verlos, la Pi tiene que estar conectada.

Los cambios se guardan al momento. «Mostrar todo» lo devuelve todo a como estaba. Ocultar algo solo lo quita de la pantalla: en la Pi no cambia nada.

## Si algo falla

Si el agente no arranca, ejecuta en la Pi `sudo ./diagnostico.sh` (desde la carpeta `pi-agent`) y manda lo que salga. No muestra el token.

| Mensaje en la app | Qué revisar |
|---|---|
| «No encuentro …» | Tailscale activado en el móvil; prueba con la IP `100.x.y.z` en lugar del nombre. |
| «No se puede conectar» | La Pi está encendida, `systemctl status saulet-pi` y `tailscale status` en la Pi. |
| «Token incorrecto» | Copia otra vez el token de `/opt/saulet-pi/config.json`. |
| «Red no permitida» | Te conectas desde una red que no es la de casa ni Tailscale (o tienes `allow_lan` desactivado). |
| El buscador no encuentra nada | Móvil en la misma Wi‑Fi; algunos routers aíslan los aparatos («aislamiento de clientes»): entonces usa Bluetooth. |
| Bluetooth no encuentra nada | Bluetooth del móvil encendido (en Android 11 o anterior, también la ubicación); en la Pi: `systemctl status saulet-pi-ble`. |
| «Demasiados intentos» | Espera 10 minutos y mira el código con `saulet-pi-info`. |
| Avisos de bajo voltaje | Fuente de alimentación floja, típico en la Pi 3. Usa la oficial. |

## Qué hay en cada carpeta

```
pi-agent/            agente para las Pi (Python, sin dependencias)
  agent.py
  config.example.json
  install.sh / uninstall.sh
android-app/         app Android (Kotlin + Jetpack Compose)
.github/workflows/   compilación automática del APK
```
