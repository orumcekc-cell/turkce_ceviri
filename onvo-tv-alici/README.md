# KonsolAltyazı — Onvo Android TV Şeffaf Altyazı Alıcı APK Projesi

Bu proje, Onvo Android TV üzerinde doğrudan PlayStation (`HDMI1`) görüntüsünün üzerinde veya Picture-in-Picture (PiP) penceresinde Türkçe altyazı göstermek için hazırlanmış **Android TV alıcı** uygulamasıdır.

## APK Dosyasını Oluşturma (2 Kolay Yol)

### Yol 1: Android Studio ile (Bilgisayarda)
1. Bu klasörü Android Studio ile açın (**Open**).
2. Gradle senkronizasyonu tamamlandığında üst menüden **Build > Build Bundle(s) / APK(s) > Build APK(s)** seçin.
3. Çıkan `app-debug.apk` dosyasını USB bellek veya Send Files to TV uygulamasıyla Onvo TV'ye atıp kurun.

### Yol 2: Kurulumsuz Bulutta Derleme (GitHub Actions)
1. GitHub'da boş bir depo açıp bu klasörün içindekileri yükleyin.
2. **Actions** sekmesine girin; otomatik olarak **KonsolAltyazi-OnvoTV-APK** (`app-debug.apk`) dosyası derlenip indirmeye hazır hale gelir.

## Onvo Android TV'de Kullanım
1. TV'de **KonsolAltyazı TV** uygulamasını açın; ekranda 6 haneli oda kodu ve **QR kod** oluşur.
2. iPhone kameranızla bu QR kodu okutun; telefonunuz doğrudan TV odasına bağlanır.
3. TV'de **Şeffaf Altyazı Başlat** düğmesine basın (veya Onvo ayar ekranını engelliyorsa **PiP Modu (İzinsiz)** düğmesini seçin).
4. TV kumandasından **HDMI1 (PlayStation)** girişine geçin; iPhone'da çevrilen her replik oyunun altında Türkçe olarak görünecektir.
