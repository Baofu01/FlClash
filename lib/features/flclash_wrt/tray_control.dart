import 'dart:async';

import 'package:fl_clash/common/common.dart';
import 'package:fl_clash/enum/enum.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'client.dart';
import 'models.dart';
import 'settings.dart';

class FlwTraySnapshot {
  const FlwTraySnapshot({
    this.configured = false,
    this.online = false,
    this.busy = false,
    this.via,
  });

  final bool configured;
  final bool online;
  final bool busy;
  final FlwEndpointKind? via;

  String get viaLabel => switch (via) {
    FlwEndpointKind.lan => '内网',
    FlwEndpointKind.remote => '外网',
    null => '',
  };

  FlwTraySnapshot copyWith({
    bool? configured,
    bool? online,
    bool? busy,
    FlwEndpointKind? via,
    bool clearVia = false,
  }) {
    return FlwTraySnapshot(
      configured: configured ?? this.configured,
      online: online ?? this.online,
      busy: busy ?? this.busy,
      via: clearVia ? null : (via ?? this.via),
    );
  }
}

class FlwTrayNotifier extends Notifier<FlwTraySnapshot> {
  final _store = FlwSettingsStore();
  Timer? _timer;
  var _seq = 0;

  @override
  FlwTraySnapshot build() {
    _timer?.cancel();
    _timer = Timer.periodic(const Duration(seconds: 30), (_) {
      unawaited(refresh(silent: true));
    });
    ref.onDispose(() {
      _timer?.cancel();
      _timer = null;
    });
    Future.microtask(() => refresh(silent: true));
    return const FlwTraySnapshot();
  }

  Future<void> refresh({bool silent = false}) async {
    final seq = ++_seq;
    if (!silent) {
      state = state.copyWith(busy: true);
    }
    try {
      final conn = await _store.load();
      if (seq != _seq) return;
      if (!conn.isConfigured) {
        state = const FlwTraySnapshot();
        return;
      }
      final client = await FlwClient.connect(conn);
      if (seq != _seq) return;
      final result = await client.detect();
      if (seq != _seq) return;
      if (!result.detected) {
        state = FlwTraySnapshot(
          configured: true,
          online: false,
          via: client.via,
        );
        return;
      }
      state = FlwTraySnapshot(
        configured: true,
        online: result.status?.online ?? result.online,
        via: client.via,
      );
    } catch (error) {
      if (seq != _seq) return;
      commonPrint.log(
        'FlClash Wrt tray refresh failed: ${compactError(error)}',
        logLevel: LogLevel.warning,
      );
      state = state.copyWith(busy: false, configured: true, online: false);
    }
  }

  Future<void> toggle() async {
    if (state.busy) return;
    final seq = ++_seq;
    state = state.copyWith(busy: true);
    try {
      final conn = await _store.load();
      if (!conn.isConfigured) {
        commonPrint.log('FlClash Wrt 未配置路由器连接', logLevel: LogLevel.warning);
        state = const FlwTraySnapshot();
        return;
      }
      final client = await FlwClient.connect(conn);
      final status = await client.toggle();
      if (seq != _seq) return;
      state = FlwTraySnapshot(
        configured: true,
        online: status.online,
        via: client.via,
      );
      commonPrint.log(
        status.online
            ? 'FlClash Wrt 代理已开启（${client.via == FlwEndpointKind.remote ? '外网' : '内网'}）'
            : 'FlClash Wrt 代理已关闭（${client.via == FlwEndpointKind.remote ? '外网' : '内网'}）',
      );
    } catch (error) {
      if (seq != _seq) return;
      commonPrint.log(
        'FlClash Wrt tray toggle failed: ${compactError(error)}',
        logLevel: LogLevel.error,
      );
      state = state.copyWith(busy: false);
      await refresh(silent: true);
    }
  }

  Future<void> setOnline(bool online) async {
    if (state.busy || !state.configured || state.online == online) return;
    final seq = ++_seq;
    state = state.copyWith(busy: true);
    try {
      final conn = await _store.load();
      if (!conn.isConfigured) {
        state = const FlwTraySnapshot();
        return;
      }
      final client = await FlwClient.connect(conn);
      final status = online ? await client.start() : await client.stop();
      if (seq != _seq) return;
      state = FlwTraySnapshot(
        configured: true,
        online: status.online,
        via: client.via,
      );
    } catch (error) {
      if (seq != _seq) return;
      commonPrint.log(
        'FlClash Wrt setOnline failed: ${compactError(error)}',
        logLevel: LogLevel.error,
      );
      state = state.copyWith(busy: false);
      await refresh(silent: true);
    }
  }
}

final flwTrayProvider = NotifierProvider<FlwTrayNotifier, FlwTraySnapshot>(
  FlwTrayNotifier.new,
);
