# Saulet Pi Controller

<img src="docs/logo.png" width="128" alt="Logo de Saulet Pi Controller">

App Android para controlar tus Raspberry Pi (Pi 400, Pi 3 B+ y Pi 3 A+) desde el móvil, estés donde estés.

- **Estado**: CPU por núcleo, temperatura, RAM, swap, disco, tiempo encendida, IPs, servicios y avisos de bajo voltaje o calor.
- **Acciones**: botones para reiniciar, apagar o lanzar tus propios scripts (los defines tú en la Pi).
- **Archivos**: navegar por las carpetas, descargar al móvil, subir desde el móvil, crear carpetas y borrar.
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

Al terminar, el instalador te muestra la **dirección**, el **puerto** y el **token**. Apúntalos para la app.

- No instala nada de pip: solo usa Python 3, que ya viene en Raspberry Pi OS. Así va bien también en la Pi 3 A+ de 512 MB.
- Arranca solo con la Pi (servicio `saulet-pi`).
- Solo acepta conexiones que llegan por Tailscale o desde la propia Pi. Desde tu WiFi o desde internet no responde.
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

1. Activa Tailscale en el móvil.
2. Pulsa **Añadir Pi** y escribe el nombre, la dirección (`pi400` o `100.x.y.z`), el puerto (`8765`) y el token.
3. Pulsa **Probar conexión** y luego **Guardar**.

En la lista ves cada Pi con un punto verde si responde, y su CPU, temperatura y RAM. Tócala para abrir las pestañas Estado, Acciones y Archivos. Si la mantienes pulsada, puedes editarla o quitarla.

## 5. Personalizar lo que se ve

Puedes ocultar cosas desde el propio móvil, por separado en cada Pi. Entra en una Pi y pulsa el **lápiz** de arriba, o mantén pulsada su tarjeta en la lista y elige **Personalizar**. Puedes apagar:

- **Pestañas** enteras: Estado, Acciones o Archivos. Siempre queda al menos una.
- Lo que se ve en la **tarjeta de la lista**: dirección, CPU, temperatura, memoria, tiempo encendida y avisos.
- Cada dato de la **pestaña Estado**: CPU, núcleos, temperatura, memoria, swap, disco, modelo, sistema, IPs…
- **Servicios** y **botones de acciones** sueltos. Para verlos, la Pi tiene que estar conectada.

Los cambios se guardan al momento. «Mostrar todo» lo devuelve todo a como estaba. Ocultar algo solo lo quita de la pantalla: en la Pi no cambia nada.

## Si algo falla

| Mensaje en la app | Qué revisar |
|---|---|
| «No encuentro …» | Tailscale activado en el móvil; prueba con la IP `100.x.y.z` en lugar del nombre. |
| «No se puede conectar» | La Pi está encendida, `systemctl status saulet-pi` y `tailscale status` en la Pi. |
| «Token incorrecto» | Copia otra vez el token de `/opt/saulet-pi/config.json`. |
| «Red no permitida» | Te estás conectando sin Tailscale (por ejemplo, con la IP de tu WiFi). |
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
