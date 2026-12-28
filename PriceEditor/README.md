# PriceEditor

Aplicación Android independiente para editar precios visibles en imágenes de productos de lencería.

## Compatibilidad y privacidad
- Android 5.1 / API 22 o superior; APK ARMv7 (armeabi-v7a).
- Operación local: el manifest no declara permiso INTERNET.
- OCR español e inglés con Tesseract4Android y modelos incluidos en el APK. Cada imagen se analiza una sola vez; el resultado negativo también se guarda para no repetir OCR inútilmente. El análisis por lotes usa un único motor Tesseract por grupo y trabaja en segundo plano con imágenes reducidas a un máximo de 1600 px para limitar RAM y CPU.
- Reconocimiento local del precio únicamente cuando el mismo recuadro OCR del borde inferior contiene el símbolo `# PriceEditor

Aplicación Android independiente para editar precios visibles en imágenes de productos de lencería.

## Compatibilidad y privacidad
- Android 5.1 / API 22 o superior; APK ARMv7 (armeabi-v7a).
- Operación local: el manifest no declara permiso INTERNET.
- OCR español e inglés con Tesseract4Android y modelos incluidos en el APK. Cada imagen se analiza una sola vez; el resultado negativo también se guarda para no repetir OCR inútilmente. El análisis por lotes usa un único motor Tesseract por grupo y trabaja en segundo plano con imágenes reducidas a un máximo de 1600 px para limitar RAM y CPU.
 seguido inmediatamente por sus dígitos. No se aceptan números aislados, talles ni códigos como precios. Se recorren todos los recuadros y candidatos, sin detenerse ante el primer número; si no aparece el símbolo, el análisis queda pendiente para reintentarse al volver a abrir la imagen. El texto OCR completo se conserva para el catálogo.
- Los originales se leen sin modificarlos. Al confirmar cada edición, se guarda inmediatamente dentro de la carpeta de origen `Imagenes editadas - AAAA-MM-DD`; no hay que esperar al final del recorrido. El archivo se escribe primero como temporal y se confirma al terminar, y el catálogo local se sincroniza para reducir pérdidas ante cierres inesperados. Sólo se guardan los productos editados.

## Funciones implementadas
- Menú inicial para abrir una carpeta de imágenes; el destino de las ediciones se crea automáticamente dentro de esa carpeta con la fecha del día, sin pedir una segunda carpeta.
- Visor de productos a pantalla completa con navegación horizontal por deslizamiento, al estilo de WhatsApp; cada imagen puede editarse antes de pasar a la siguiente.
- Pantalla final de carpeta editada con miniaturas, previsualización individual y selección múltiple.
- Recorrido de subcarpetas para encontrar imágenes.
- Previsualización y edición del precio sobre la posición localizada por las cajas de texto de Tesseract; no usa coordenadas fijas ni permite desplazar la máscara y dejar expuesto el precio anterior. El fondo de la zona se reconstruye interpolando muestras de los bordes superior, inferior y laterales, y el texto nuevo ajusta su tamaño y contraste para integrarse. Cada confirmación guarda inmediatamente una nueva versión sin reemplazar el original ni la edición anterior. Los temporales incompletos se excluyen de la galería y de la importación de originales.
- El editor muestra el estado del análisis automático y el diálogo de edición precarga el precio reconocido junto con el último precio guardado para facilitar correcciones.
- Catálogo local persistente con tipo, número, nombre de archivo, precio original, precio actual y texto OCR.
- Asignación manual del tipo para ordenar el catálogo mientras se prepara el clasificador visual.
- Búsqueda y comparación lado a lado de imagen original e imagen editada.
- Compartir una, varias o todas las imágenes editadas como imágenes individuales (sin ZIP).
- Exportación de planilla compatible con Excel (.xls, SpreadsheetML), ordenada por tipo y número; al terminar de exportar se ofrece abrirla con una aplicación compatible.

## Pendiente
La categoría automática especializada aún no está implementada: la asignación de tipo es manual y no se presenta como clasificación por IA. El clasificador futuro deberá usar exclusivamente píxeles RGB y devolver «Por revisar» cuando no tenga confianza suficiente. La detección de precio por OCR es una sugerencia para confirmar, no una extracción infalible. Si no encuentra un importe con ubicación fiable, no permite editarlo ni cubre una zona al azar. El relleno adaptativo reconstruye color y gradiente local; no es un inpainting generativo y debe validarse visualmente en fotos con fondos muy texturados. El OCR automático conserva el texto completo reconocido; todavía no convierte cada dato descriptivo (marca, talle, color, código, etc.) en campos estructurados independientes. Falta validar el flujo en un dispositivo físico Android 5.1/ARMv7 y probar cargas grandes en memoria limitada.

## Compilación
El workflow PriceEditor Android compila PriceEditor/app con GitHub Actions. El APK de debug se publica como artefacto sólo si Gradle termina correctamente.
