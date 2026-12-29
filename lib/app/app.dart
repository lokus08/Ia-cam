import 'package:material_ui/material_ui.dart';

import '../presentation/screens/home_shell_screen.dart';

/// Aplicación principal IA-Cam con tema OLED oscuro optimizado para Galaxy S25 Ultra (AMOLED 120 Hz).
class IaCamApp extends StatelessWidget {
  const IaCamApp({super.key});

  @override
  Widget build(BuildContext context) {
    final colorScheme = ColorScheme.fromSeed(
      seedColor: const Color(0xFF00E5FF),
      brightness: Brightness.dark,
      surface: const Color(0xFF0C1017),
    );

    return MaterialApp(
      title: 'IA-Cam Offline',
      debugShowCheckedModeBanner: false,
      themeMode: ThemeMode.dark,
      darkTheme: ThemeData(
        useMaterial3: true,
        brightness: Brightness.dark,
        colorScheme: colorScheme,
        scaffoldBackgroundColor: const Color(0xFF06080C),
        appBarTheme: const AppBarTheme(
          backgroundColor: Color(0xFF06080C),
          elevation: 0,
          scrolledUnderElevation: 0,
        ),
      ),
      home: const HomeShellScreen(),
    );
  }
}
