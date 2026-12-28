# PriceEditor

Aplicación Android independiente para editar precios visibles en imágenes de productos de lencería.

## Compatibilidad y privacidad
- Android 5.1 / API 22 o superior; APK ARMv7 (armeabi-v7a).
- Operación local: el manifest no declara permiso INTERNET.
- OCR español e inglés con Tesseract4Android y modelos incluidos en el APK.
- Los originales se leen sin modificarlos. Las imágenes editadas se escriben en una carpeta de destino elegida por el usuario.

## Funciones implementadas
- Selección persistente de una carpeta de originales y otra carpeta separada de editados.
- Recorrido de subcarpetas para encontrar imágenes.
- Previsualización de imagen y edición del precio mediante superposición; se pueden guardar nuevas versiones sin reemplazar el original ni la edición anterior.
- El diálogo de edición muestra el precio original sugerido por OCR y el último precio guardado para facilitar nuevas correcciones.
- Catálogo local persistente con tipo, número, nombre de archivo, precio original, precio actual y texto OCR.
- Asignación manual del tipo para ordenar el catálogo mientras se prepara el clasificador visual.
- Búsqueda y comparación lado a lado de imagen original e imagen editada.
- Exportación de planilla compatible con Excel (.xls, SpreadsheetML), ordenada por tipo y número.

## Pendiente
La categoría automática especializada aún no está implementada: la asignación de tipo es manual y no se presenta como clasificación por IA. El clasificador futuro deberá usar exclusivamente píxeles RGB y devolver «Por revisar» cuando no tenga confianza suficiente. La detección de precio por OCR es una sugerencia para confirmar, no una extracción infalible. Falta validar el flujo en un dispositivo físico Android 5.1/ARMv7 y probar cargas grandes en memoria limitada.

## Compilación
El workflow PriceEditor Android compila PriceEditor/app con GitHub Actions. El APK de debug se publica como artefacto sólo si Gradle termina correctamente.
