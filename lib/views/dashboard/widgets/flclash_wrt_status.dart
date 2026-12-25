import 'dart:async';

import 'package:fl_clash/enum/enum.dart';
import 'package:fl_clash/features/flclash_wrt/flclash_wrt.dart';
import 'package:fl_clash/providers/providers.dart';
import 'package:fl_clash/ui/icons/icons.dart';
import 'package:fl_clash/ui/ui.dart';
import 'package:fl_clash/views/dashboard/layout.dart';
import 'package:fl_clash/views/dashboard/style.dart';
import 'package:fl_clash/widgets/widgets.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'card.dart';

const _modes = <String, String>{
  'smart': '智能',
  'proxy': '全局',
  'direct': '直连',
};

/// Control-row switch: reflects router FlClash Wrt online state and toggles it.
class FlClashWrtTile extends ConsumerWidget {
  const FlClashWrtTile({super.key});

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final density = DashboardDensityScope.of(context);
    final metrics = density.isCompact
        ? (
            padding: const EdgeInsets.fromLTRB(10, 0, 12, 0),
            radius: dashboardCardRadius(density),
            icon: 36.0,
            subtitle: false,
          )
        : (
            padding: const EdgeInsets.fromLTRB(12, 0, 16, 0),
            radius: dashboardCardRadius(density),
            icon: 40.0,
            subtitle: true,
          );
    final flw = ref.watch(flwTrayProvider);
    final enabled = flw.configured && !flw.busy;
    final online = flw.online;
    void change(bool value) {
      if (!enabled) return;
      unawaited(ref.read(flwTrayProvider.notifier).setOnline(value));
    }

    return DashboardCard(
      padding: EdgeInsets.zero,
      child: DashboardSwitchRow(
        glyph: online ? AppGlyphs.wifi : AppGlyphs.wifiOff,
        title: 'FlClash Wrt',
        subtitle: metrics.subtitle
            ? (!flw.configured
                  ? '未配置'
                  : flw.busy
                  ? '检测中'
                  : [
                      online ? '运行中' : '已停止',
                      if (flw.viaLabel.isNotEmpty) flw.viaLabel,
                    ].join(' · '))
            : null,
        value: online,
        iconSize: metrics.icon,
        padding: metrics.padding,
        radius: metrics.radius,
        color: Colors.transparent,
        onTap: enabled ? () => change(!online) : null,
        onChanged: enabled ? change : null,
      ),
    );
  }
}

class FlClashWrtStatusCard extends ConsumerStatefulWidget {
  const FlClashWrtStatusCard({super.key});

  @override
  ConsumerState<FlClashWrtStatusCard> createState() =>
      _FlClashWrtStatusCardState();
}

class _FlClashWrtStatusCardState extends ConsumerState<FlClashWrtStatusCard> {
  final _store = FlwSettingsStore();
  FlwConnection _conn = const FlwConnection(host: '192.168.6.1');
  FlwStatus? _status;
  FlwEndpointKind? _activeVia;
  String? _tip;
  var _busy = false;
  Timer? _timer;

  @override
  void initState() {
    super.initState();
    unawaited(_bootstrap());
    _timer = Timer.periodic(const Duration(seconds: 30), (_) {
      if (!_busy) unawaited(_refresh(silent: true));
    });
  }

  @override
  void dispose() {
    _timer?.cancel();
    super.dispose();
  }

  Future<void> _bootstrap() async {
    final conn = await _store.load();
    if (!mounted) return;
    setState(() => _conn = conn);
    await _refresh();
  }

  Future<void> _refresh({bool silent = false}) async {
    if (_busy) return;
    if (!_conn.isConfigured) {
      setState(() {
        _status = null;
        _tip = '未配置路由器';
      });
      return;
    }
    setState(() {
      _busy = true;
      if (!silent) _tip = null;
    });
    try {
      final client = await FlwClient.connect(_conn);
      final result = await client.detect();
      if (!mounted) return;
      setState(() {
        _status = result.status;
        _activeVia = client.via;
        if (!result.detected) {
          _tip = result.reason ?? '未检测到 FlClash Wrt';
        } else if (result.status == null) {
          _tip = result.reason ?? '已检测到，状态未知';
        } else {
          _tip = null;
        }
      });
    } catch (e) {
      if (!mounted) return;
      setState(() {
        _status = null;
        _activeVia = null;
        _tip = '$e';
      });
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  void _openPage() {
    ref.read(currentPageLabelProvider.notifier).toPage(PageLabel.flclashWrt);
  }

  String get _headline {
    final status = _status;
    if (status == null) return _tip ?? '未连接';
    return status.online ? '运行中' : '已停止';
  }

  String get _detail {
    final status = _status;
    final via = switch (_activeVia) {
      FlwEndpointKind.lan => '内网',
      FlwEndpointKind.remote => '外网',
      null => null,
    };
    final addr = _activeVia == FlwEndpointKind.remote
        ? (_conn.remoteDisplay.isNotEmpty ? _conn.remoteDisplay : _conn.host)
        : (_conn.lanDisplay.isNotEmpty ? _conn.lanDisplay : _conn.host);
    if (status == null) {
      return [if (via != null) via, addr].whereType<String>().join(' · ');
    }
    final mode = _modes[status.mode] ?? status.mode;
    final parts = <String>[
      if (via != null) via,
      addr,
      mode,
      if (status.version != null && status.version!.isNotEmpty) status.version!,
    ];
    return parts.join(' · ');
  }

  DashboardChip? get _chip {
    final status = _status;
    if (status == null) {
      return DashboardChip(
        label: _busy ? '检测中' : '离线',
        tone: _busy ? DashboardChipTone.idle : DashboardChipTone.warn,
      );
    }
    if (status.online) {
      return const DashboardChip(label: '在线', tone: DashboardChipTone.ok);
    }
    return const DashboardChip(label: '停止', tone: DashboardChipTone.warn);
  }

  @override
  Widget build(BuildContext context) {
    final density = DashboardDensityScope.of(context);
    final mobile = !density.isDesktop;
    final scale = DashboardDensityScope.scaleOf(context);
    final figure = mobile
        ? (style: AppTextStyle.title1, top: 12.0)
        : density.isCompact
        ? (style: AppTextStyle.title2, top: 8.0)
        : (style: AppTextStyle.title2, top: 10.0);
    final status = _status;
    final flw = ref.watch(flwTrayProvider);
    final switchEnabled = flw.configured && !flw.busy;
    return DashboardCard(
      semanticLabel: 'FlClash Wrt',
      onTap: _openPage,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        mainAxisSize: mobile ? MainAxisSize.min : MainAxisSize.max,
        children: [
          DashboardCardHeader(
            glyph: status?.online == true ? AppGlyphs.wifi : AppGlyphs.wifiOff,
            title: 'FlClash Wrt',
            trailing: [
              ?_chip,
              DashboardSwitch(
                value: flw.online,
                semanticLabel: 'FlClash Wrt',
                onChanged: switchEnabled
                    ? (value) {
                        unawaited(
                          ref.read(flwTrayProvider.notifier).setOnline(value),
                        );
                      }
                    : null,
              ),
              Transform.translate(
                offset: const Offset(8, 0),
                child: DashboardIconButton(
                  glyph: AppGlyphs.refresh,
                  tooltip: '刷新',
                  onPressed: _busy
                      ? null
                      : () {
                          unawaited(_refresh());
                          unawaited(
                            ref.read(flwTrayProvider.notifier).refresh(),
                          );
                        },
                ),
              ),
            ],
          ),
          SizedBox(height: figure.top),
          Text(
            _headline,
            style: DashboardText.figure(context, figure.style),
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
          ),
          SizedBox(height: 6 * scale),
          Text(
            _detail,
            style: DashboardText.unit(context, AppTextStyle.footnote),
            maxLines: 2,
            overflow: TextOverflow.ellipsis,
          ),
          if (status?.healthText case final health?
              when health.isNotEmpty) ...[
            SizedBox(height: 6 * scale),
            Text(
              health,
              style: DashboardText.unit(context, AppTextStyle.footnote),
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
            ),
          ],
          if (density.isDesktop) const Spacer(),
        ],
      ),
    );
  }
}
