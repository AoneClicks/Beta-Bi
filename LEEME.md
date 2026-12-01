# Confluencia PRO v4.1

Bot de señales M1 para Pocket Option que funciona **solo con el modo FEED EXACTO** (Pocket Option web dentro de la app).

## Cambios v4.2 (historial y aprendizaje; el motor de señales no se tocó)
- **No se pierden operaciones:** si cambias de par con una operación abierta, o cierras la app antes de que venza, queda guardada como "sin datos" (no cuenta en el acierto ni en el aprendizaje, pero queda el registro).
- **Corrección segura:** tocar la señal ya no cambia nada. Para corregir el resultado de la última operación pulsa **✎** y elige Acierto, Fallo o Empate. Cada operación tiene un id, así la corrección cae siempre en la fila correcta, aunque el historial pase de 3.000.
- **Historial más completo para estudiar patrones:** ahora guarda el par, la hora y el precio de entrada, el precio de salida, el umbral que estaba activo y la firma del Modelo PC (patrón, ADX, RSI, posición en el rango y cuerpo).
- **Estadística por par** en la pantalla principal.
- **Exportar como archivo:** el CSV se guarda donde elijas (Descargas, Drive...). Antes se mandaba como texto y con mucho historial la app se cerraba.
- **Importar historial (CSV):** vuelve a cargar un CSV exportado (también los de la v4.1), sin duplicar filas. Sirve para no perder el aprendizaje si reinstalas la app.

## Cambios v4.1
- **Una sola conexión:** se quitaron el escáner de pantalla, el permiso de superposición y los botones Iniciar/Detener. Ya no hay dos conexiones a la vez.
- **Arreglado "no envía señales":** antes la fuerza era el promedio de 11 módulos y casi nunca llegaba a 70 (en una prueba con 2.960 velas solo salieron 18 señales). Ahora el **Modelo PC** decide (su confianza usa la misma escala que tu umbral de 70) y los demás módulos confirman (+ hasta 10) o restan (−8 a −23 si no confirman o van en contra).
- **Umbral por rachas:** después de varias pérdidas seguidas sube como máximo 10 puntos sobre tu umbral (antes llegaba a 88 y dejaba el bot callado).
- **Módulos redundantes quitados:** Kalman y Wavelet (medían la misma tendencia que EWMA), CUSUM (el mismo impulso corto que Impulso/EWMA) y Patrones (los mismos patrones que ya lee el Modelo PC). Quedan: Modelo PC, EWMA, MTF, PACF, Impulso, más los filtros GARCH y MAD.
- **MTF corregido:** la lectura de "M1" usaba por error las 3 últimas velas.
- **Velas del feed corregidas:** se ignoran las velas del historial que no son de 1 minuto (si el gráfico estaba en otra temporalidad se mezclaban), y la vela actual que manda el bróker ahora sí actualiza su cierre con los ticks en vivo.
- **Conexión más robusta:** el lector se instala también al terminar de cargar la página, y el panel muestra cuántos mensajes llegan, para saber si el feed está funcionando.

## NUEVO v4.0: MODO FEED EXACTO (tomado de tu bot de PC)
Desde la pantalla principal pulsa **"Abrir Pocket Option con FEED EXACTO"**. Se abre la web de Pocket Option dentro de la app (empieza en la cuenta demo). Entra con tu usuario y abre cualquier par OTC.
- La app escucha el flujo de precios igual que la extensión de tu bot de PC (mismo hook.js y mismo lector feed.py, pasados a Java). Solo escucha: no envía nada al bróker y no lee contraseñas.
- **Velas M1 exactas** construidas con los ticks y la hora del servidor. El historial que manda Pocket al abrir el gráfico prepara el modelo enseguida.
- **Señales 1M automáticas:** al cerrar cada vela la app decide para la vela que empieza. Tienes **10 s para entrar** (con cuenta atrás, pitido y vibración).
- **Botón 5S:** señal de 5 segundos con los ticks reales.
- **Resultados exactos:** la entrada es el primer tick después de la señal más tu demora, y la salida el último tick a los 60 s (o a los 5 s). Ya no hay errores de lectura.
- Cambia de par cuando quieras: la app sigue el que estés viendo.
- Panel abajo: ▾ muestra los 11 módulos, — lo minimiza y "1M auto" activa o desactiva las señales automáticas.


## Novedades v3.2 (tomadas de tu bot de PC OTC Broker Sync v4.3)
- **Modelo PC** como módulo principal: el modelo de lectura de velas de strategy.py pasado a Java con 7 patrones, umbrales que se adaptan, rachas, contexto de 3 velas, posición en el rango, 15 filtros (ADX, RSI, ATR, volatilidad, impulso, EMA y MACD) y conteo de ticks. Se comprobó que decide **exactamente igual** que el Python en 3.300 situaciones.
  Necesita ver 30 velas o más en la zona: aleja el zoom del gráfico.
- **Wilson**: el bloqueo y el refuerzo usan el intervalo de confianza de Wilson, como la PC, sin perder tu regla de 10 pérdidas o 10 aciertos.
- **Umbral por rachas** (DynamicThreshold de la PC): tu umbral (70) es la base. Sube con cada pérdida seguida, con un tope de 88, y baja 5 con cada acierto.

## Aprendizaje automático (v3.1)
- Cada señal tiene una **firma**: razón principal, dirección y tramo de fuerza (por ejemplo `martillo|CALL|70`).
- **Bloqueo:** una firma con 10 o más pérdidas y un acierto estimado por debajo del equilibrio deja de enviarse. La app la sigue verificando **en silencio** ("sombra"), así que si mejora se desbloquea sola.
- **Refuerzo:** una firma con 10 o más aciertos y un acierto estimado al menos 5 puntos sobre el equilibrio se envía aunque su fuerza quede hasta 10 puntos bajo el umbral.
- **Pesos que se adaptan:** cada módulo gana o pierde peso (entre x0.3 y x1.8) según lo que de verdad acierta cuando vota. Hacen falta 20 votos para empezar a ajustarlo.
- Las estimaciones están suavizadas, para no sacar conclusiones con muy pocas operaciones.

## Verificación de resultados (corregida)
- 1M: la app sigue la vela operada por su posición hasta que aparece la vela siguiente, aunque el gráfico se desplace. Así ya no confunde la vela nueva con la operada, que era lo que hacía marcar como perdidas operaciones ganadas.
- Si aun así un resultado sale mal, **toca el resultado en el panel** para corregirlo: acierto → fallo → empate. Las correcciones se marcan en el historial y el aprendizaje las usa.

## Cómo conseguir el APK (gratis, desde el celular)
1. Crea una cuenta en github.com y un repositorio nuevo, por ejemplo `confluencia-pro`.
2. Sube todos los archivos de esta carpeta **respetando las carpetas**, también `.github/workflows/build.yml`.
3. Entra en la pestaña **Actions** del repositorio. La compilación arranca sola y tarda unos 4 minutos.
4. Al terminar, ve a **Releases** (en la página principal del repositorio) y descarga `ConfluenciaPRO.apk`.
5. Instálalo. Android te pedirá permitir "instalar apps desconocidas".

Cada vez que cambies un archivo en GitHub se genera un APK nuevo.

## Uso
1. Abre la app y pulsa **"Abrir Pocket Option con FEED EXACTO"**.
2. Entra con tu cuenta y abre **EUR/USD OTC** con el gráfico en **M1**.
3. Espera a que el panel diga que hay 31 velas listas. Luego las señales 1M salen solas.

Úsalo primero en la cuenta DEMO. Con menos de 100 operaciones el porcentaje no es fiable.
