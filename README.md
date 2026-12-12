# SoloLatino CloudStream

Extensión experimental e independiente para consultar el catálogo público de SoloLatino desde CloudStream.

Incluye películas, series, búsqueda, episodios y selección de servidores. El proveedor solo entrega enlaces que el sitio expone sin autenticación ni restricciones técnicas; no incorpora vídeos ni credenciales.

**Estado:** el `.cs3` compila y se instala, pero en Android la portada recibió `SoloLatino: HTTP 403` el 12 de diciembre de 2026. Esto sucede antes de cargar fichas o reproductores, por lo que la extensión no está operativa. Caso de referencia: `https://sololatino.net/pelicula/los-fantasmas-de-mis-ex`, que el usuario pudo reproducir en el navegador del móvil.

El sitio respondió 403 a la petición de catálogo de CloudStream. La versión 2 prueba la dirección normal de la primera página sin `?page=1`, porque ambas extensiones consultaban la primera página con ese parámetro. Esta hipótesis aún requiere prueba en Android; no se debe presentar la versión como funcional hasta entonces. No se implementarán técnicas para eludir controles de acceso del sitio.

Para instalarla cuando GitHub Actions termine, agrega a CloudStream:

`https://raw.githubusercontent.com/Lumina1724/SoloLatinoCloudStream/builds/repo.json`

El proyecto utiliza la API pública de CloudStream. No está afiliado a SoloLatino ni al autor de otras extensiones.
