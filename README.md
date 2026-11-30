# Caleb

App para saber quién te dejó de seguir en Instagram, hecha para que la use cualquier
persona con su propia cuenta.

## Cómo funciona

- **Sin servidor.** No hay backend: las listas y las fotos viven solo en el teléfono
  de cada persona (almacenamiento local de la app).
- **Login propio en el teléfono (app de Android).** La persona entra en la pantalla
  oficial de Instagram dentro del shell (`IgLoginActivity`). Su contraseña la recibe
  solo Instagram; la app no la ve, no la guarda y no la envía a ningún servidor.
  Con esa sesión, y solo con ella, el shell lee la lista de seguidores y seguidos
  de su propia cuenta, página a página y con pausas, y la entrega a la web.
- **Importación oficial (PWA y Android).** Sin entrar, la persona puede importar la
  exportación oficial de Instagram (Centro de cuentas → Exportar tu información →
  Seguidores y seguidos, JSON): `followers_1.json` y `following.json`.
- **Comparación.** Cada lectura es una foto. La app compara la última foto con la
  anterior y muestra quién se fue, quién llegó y quién no te sigue de vuelta.

## Piezas

- `docs/` — la PWA (GitHub Pages): `index.html` con toda la app, `sw.js`,
  `manifest.webmanifest`, iconos.
- `android/` — el shell Android (Kotlin, paquete `com.oscarvelz.caleb`):
  `MainActivity` carga la PWA publicada y expone `window.CalebNative`;
  `IgLoginActivity` es la puerta de la cuenta propia.
- `.github/workflows/android.yml` — construye el APK en CI; firma solo si existen
  los secretos `CALEB_KS_B64` / `CALEB_KS_PASS` del environment `release`.

## Publicación

1. Crear el repo público `Oscarvelz/Caleb` y subir este árbol a `main`
   (Pages sirve `docs/`).
2. Crear la llave de firma propia de la app y guardarla fuera del repo.
3. El primer build de CI deja un APK sin firmar; se firma en privado con esa
   llave y se publica como release `android-1` con el asset `Caleb.apk`.
