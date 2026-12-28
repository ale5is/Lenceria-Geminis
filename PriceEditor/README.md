# PriceEditor

Aplicación Android independiente para editar precios visibles en imágenes de productos de lencería.

## Compatibilidad
- Android 5.1 / API 22 o superior; objetivo inicial ARMv7.
- Operación local: no se declara permiso `INTERNET`.
- El original de cada imagen deberá conservarse sin modificaciones; las ediciones se exportarán como una copia.

## Estado honesto
Incluye importación y edición básica de imágenes, exportación PNG y OCR local con Tesseract4Android (modelos español e inglés empaquetados en el APK por GitHub Actions). El OCR es independiente de la clasificación y no sube imágenes. Todavía no incluye un clasificador visual entrenado. No se asignarán categorías por nombre, OCR ni metadatos: la futura clasificación recibirá exclusivamente píxeles RGB y devolverá «Por revisar» si la confianza es insuficiente. No se incorporará un modelo genérico como si reconociera de forma fiable las subcategorías de lencería.

## Compilación
El workflow `PriceEditor Android` compila `PriceEditor/app` con GitHub Actions. El APK de debug se publica como artefacto sólo si Gradle termina correctamente.
