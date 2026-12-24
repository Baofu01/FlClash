import 'dart:convert';

import 'package:shared_preferences/shared_preferences.dart';

import 'models.dart';

const _prefsKey = 'flclash_wrt_connection';

class FlwSettingsStore {
  Future<FlwConnection> load() async {
    final prefs = await SharedPreferences.getInstance();
    final raw = prefs.getString(_prefsKey);
    if (raw == null || raw.isEmpty) {
      return const FlwConnection(host: '192.168.6.1');
    }
    try {
      final json = jsonDecode(raw);
      if (json is Map<String, dynamic>) {
        return FlwConnection.fromJson(json);
      }
      if (json is Map) {
        return FlwConnection.fromJson(Map<String, dynamic>.from(json));
      }
    } catch (_) {}
    return const FlwConnection(host: '192.168.6.1');
  }

  Future<void> save(FlwConnection connection) async {
    final prefs = await SharedPreferences.getInstance();
    await prefs.setString(_prefsKey, jsonEncode(connection.toJson()));
  }
}
