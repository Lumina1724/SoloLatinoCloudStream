# SoloLatino CloudStream

Extensión experimental e independiente para consultar el catálogo público de SoloLatino desde CloudStream.

Incluye películas, series, búsqueda, episodios y selección de servidores. El proveedor solo entrega enlaces que el sitio expone sin autenticación ni restricciones técnicas; no incorpora vídeos ni credenciales.


**Versión 3 experimental**. En Android se observó un 403 en la portada. Las secciones ahora cargan por separado y en orden. Si ninguna devuelve fichas, se muestran los resultados por sección. La búsqueda funciona por separado desde la lupa. Se mantienen las cookies de la ficha para solicitar el reproductor al mismo sitio y se reconocen fuentes HTML5, MP4 y HLS públicas.

Las pruebas locales con datos simulados cubren fallos parciales y totales, reconocimiento de fichas y formatos. Falta confirmar catálogo y reproducción en Android. No hay un dispositivo conectado para probarlos.

Para instalar, agrega a CloudStream:

`https://raw.githubusercontent.com/Lumina1724/SoloLatinoCloudStream/builds/repo.json`


## Versión 4 experimental

La v3 ya muestra películas en Android según la prueba del usuario. La v4 usa español general (es). En la lupa comprueba el filtro de proveedores y selecciona SoloLatino Fix. La búsqueda rápida usa hasta 400 fichas recientes en memoria. Al confirmar la consulta también se busca en el sitio.

Se reconocen marcos con carga diferida y respuestas JSON anidadas. Si no se obtiene vídeo, un aviso temporal indica la etapa o el dominio sin mostrar cookies ni direcciones completas. Falta validar los servidores y la búsqueda en Android.
