import 'package:fl_clash/common/common.dart';
import 'package:fl_clash/ui/icons/icons.dart';
import 'package:fl_clash/widgets/widgets.dart';
import 'package:flutter/widgets.dart';

import 'client.dart';
import 'models.dart';
import 'settings.dart';

class FlClashWrtEntry extends StatelessWidget {
  const FlClashWrtEntry({super.key});

  @override
  Widget build(BuildContext context) {
    return ListItem.open(
      title: const Text('FlClash Wrt'),
      subtitle: const Text('管理路由器上的代理'),
      leading: const GlyphIcon(AppGlyphs.wifi),
      widget: const FlClashWrtView(),
    );
  }
}

class FlClashWrtView extends StatefulWidget {
  const FlClashWrtView({super.key});

  @override
  State<FlClashWrtView> createState() => _FlClashWrtViewState();
}

class _FlClashWrtViewState extends State<FlClashWrtView> {
  static const _modes = <(String, String)>[
    ('smart', '智能自适应'),
    ('rule', '订阅原规则'),
    ('global', '全局代理'),
    ('direct', '全部直连'),
  ];

  final _store = FlwSettingsStore();

  FlwConnection _conn = const FlwConnection(host: '192.168.6.1');
  FlwClient? _client;
  FlwStatus? _status;
  Map<String, dynamic> _groups = {};
  String? _tip;
  bool _busy = false;
  bool _ready = false;

  @override
  void initState() {
    super.initState();
    _restore();
  }

  Future<void> _restore() async {
    final conn = await _store.load();
    if (!mounted) return;
    setState(() {
      _conn = conn;
      _ready = true;
    });
    if (conn.isConfigured) {
      await _detect(silent: true);
    }
  }

  Future<void> _persist(FlwConnection conn) async {
    setState(() => _conn = conn);
    await _store.save(conn);
  }

  Future<void> _run(
    Future<void> Function() action, {
    bool silent = false,
  }) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      if (!silent) _tip = null;
    });
    try {
      await action();
    } on FlwException catch (e) {
      if (!mounted) return;
      setState(() => _tip = e.message);
      dialogs.showBanner(e.message, level: BannerLevel.error);
    } catch (e) {
      if (!mounted) return;
      final msg = '$e';
      setState(() => _tip = msg);
      dialogs.showBanner(msg, level: BannerLevel.error);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _detect({bool silent = false}) async {
    await _run(() async {
      if (!_conn.isConfigured) {
        throw FlwException('请填写内网或外网地址，并设置密码');
      }
      await _store.save(_conn);
      final client = await FlwClient.connect(_conn);
      final result = await client.detect();
      if (!result.detected) {
        setState(() {
          _client = null;
          _status = null;
          _groups = {};
          _tip = result.reason ?? '未检测到 FlClash Wrt';
        });
        if (!silent) {
          dialogs.showBanner(_tip!, level: BannerLevel.warning);
        }
        return;
      }
      final via = client.via == FlwEndpointKind.remote ? '外网' : '内网';
      setState(() {
        _client = client;
        _status = result.status;
        _tip = result.status?.online == true
            ? '运行中（$via）'
            : '已连接（$via），当前未运行';
      });
      if (!silent) {
        dialogs.showBanner(_tip!);
      }
    }, silent: silent);
  }

  Future<void> _refresh() async {
    final client = _client;
    if (client == null) {
      await _detect();
      return;
    }
    await _run(() async {
      final status = await client.statusOp();
      setState(() {
        _status = status;
        _tip = status.online ? '运行中' : '已停止';
      });
    });
  }

  Future<void> _setOnline(bool on) async {
    final client = _client;
    if (client == null) return;
    await _run(() async {
      final status = on ? await client.start() : await client.stop();
      setState(() {
        _status = status;
        _tip = on ? '已启动' : '已停止';
      });
      dialogs.showBanner(_tip!);
    });
  }

  Future<void> _setBoot(bool on) async {
    final client = _client;
    if (client == null) return;
    await _run(() async {
      final status = await client.setBoot(on);
      setState(() => _status = status);
    });
  }

  Future<void> _setMode(String mode) async {
    final client = _client;
    if (client == null) return;
    await _run(() async {
      final status = await client.setMode(mode);
      setState(() {
        _status = status;
        _tip = '已切换为 ${status.modeLabel}';
      });
      dialogs.showBanner(_tip!);
    });
  }

  Future<void> _loadGroups() async {
    final client = _client;
    if (client == null) return;
    await _run(() async {
      final groups = await client.groups();
      setState(() => _groups = groups);
      if (groups.isEmpty) {
        dialogs.showBanner('当前没有可选代理组', level: BannerLevel.warning);
      }
    });
  }

  Future<void> _choose(String group, String name) async {
    final client = _client;
    if (client == null) return;
    await _run(() async {
      await client.choose(group, name);
      final groups = await client.groups();
      setState(() {
        _groups = groups;
        _tip = '已切换 $group → $name';
      });
    });
  }

  String _bytes(int n) {
    if (n < 1024) return '$n B';
    if (n < 1024 * 1024) return '${(n / 1024).toStringAsFixed(1)} KB';
    if (n < 1024 * 1024 * 1024) {
      return '${(n / (1024 * 1024)).toStringAsFixed(1)} MB';
    }
    return '${(n / (1024 * 1024 * 1024)).toStringAsFixed(2)} GB';
  }

  String _maskPassword(String password) {
    if (password.isEmpty) return '未设置';
    return '••••••••';
  }

  Widget _routerSection() {
    final lan = _conn.lanDisplay;
    final remote = _conn.remoteDisplay;
    return generateSection(
      title: '路由器',
      items: [
        ListItem.input(
          leading: const GlyphIcon(AppGlyphs.wifi),
          title: const Text('内网地址'),
          subtitle: Text(lan.isEmpty ? '例如 192.168.6.1' : lan),
          dialogTitle: '内网地址',
          value: lan.isEmpty ? _conn.host : lan,
          hintText: '192.168.6.1',
          onChanged: (value) {
            if (value == null) return;
            _persist(_conn.withAddressInput(value, FlwEndpointKind.lan));
          },
        ),
        ListItem.input(
          leading: const GlyphIcon(AppGlyphs.wifi),
          title: const Text('外网地址'),
          subtitle: Text(
            remote.isEmpty
                ? '例如 https://router.example.com'
                : remote,
          ),
          dialogTitle: '外网地址',
          value: remote.isEmpty ? _conn.remoteHost : remote,
          hintText: 'https://xxx.trycloudflare.com',
          onChanged: (value) {
            if (value == null) return;
            _persist(_conn.withAddressInput(value, FlwEndpointKind.remote));
          },
        ),
        ListItem.input(
          title: const Text('用户'),
          subtitle: Text(_conn.username),
          dialogTitle: '用户名',
          value: _conn.username,
          onChanged: (value) {
            if (value == null) return;
            _persist(
              _conn.copyWith(
                username: value.trim().isEmpty ? 'root' : value.trim(),
              ),
            );
          },
        ),
        ListItem.input(
          title: const Text('密码'),
          subtitle: Text(_maskPassword(_conn.password)),
          dialogTitle: '密码',
          value: _conn.password,
          onChanged: (value) {
            if (value == null) return;
            _persist(_conn.copyWith(password: value));
          },
        ),
        ListItem(
          title: const Text('检测连接'),
          subtitle: Text(_tip ?? '优先内网，不通再试外网'),
          trailing: const GlyphIcon(AppGlyphs.search),
          onTap: _busy ? null : () => _detect(),
        ),
      ],
    );
  }

  Widget _statusSection(FlwStatus status) {
    return generateSection(
      title: '状态',
      footer: status.healthText,
      items: [
        ListItem.toggle(
          leading: GlyphIcon(
            status.online ? AppGlyphs.wifi : AppGlyphs.wifiOff,
          ),
          title: const Text('路由器代理'),
          subtitle: Text(
            status.online
                ? '运行中${status.version != null ? ' · ${status.version}' : ''}'
                : '已停止',
          ),
          value: status.online,
          onChanged: _busy ? null : _setOnline,
        ),
        ListItem.options(
          title: const Text('分流模式'),
          options: _modes.map((e) => e.$1).toList(),
          value: _modes.any((e) => e.$1 == status.mode)
              ? status.mode
              : 'smart',
          textBuilder: (mode) => _modes
              .firstWhere(
                (e) => e.$1 == mode,
                orElse: () => (mode, mode),
              )
              .$2,
          onChanged: (mode) {
            if (_busy || mode == status.mode) return;
            _setMode(mode);
          },
        ),
        ListItem.toggle(
          title: const Text('开机自启'),
          value: status.boot,
          onChanged: _busy ? null : _setBoot,
        ),
        ListItem(
          title: const Text('流量'),
          subtitle: Text('↓ ${_bytes(status.down)}  ↑ ${_bytes(status.up)}'),
          trailing: Text(
            '${status.count} 连接',
            style: context.listValueStyle,
          ),
          onTap: _busy ? null : _refresh,
        ),
      ],
    );
  }

  List<Widget> _groupItems() {
    final items = <Widget>[];
    for (final name in _groups.keys) {
      final data = _groups[name];
      final all = data is Map && data['all'] is List
          ? List<String>.from((data['all'] as List).map((e) => '$e'))
          : <String>[];
      if (all.isEmpty) {
        items.add(ListItem(title: Text(name), subtitle: const Text('无节点')));
        continue;
      }
      final now = data is Map ? '${data['now'] ?? ''}' : '';
      final current = all.contains(now) ? now : all.first;
      items.add(
        ListItem.options(
          title: Text(name),
          options: all,
          value: current,
          textBuilder: (v) => v,
          onChanged: (node) {
            if (_busy) return;
            _choose(name, node);
          },
        ),
      );
    }
    return items;
  }

  Widget _groupsSection() {
    final count = _groups.length;
    return generateSection(
      title: '节点',
      items: [
        ListItem(
          title: const Text('刷新节点'),
          subtitle: Text(
            count == 0 ? '从路由器加载 Selector 分组' : '已加载 $count 个分组',
          ),
          trailing: const GlyphIcon(AppGlyphs.refresh),
          onTap: _busy ? null : _loadGroups,
        ),
        ..._groupItems(),
      ],
    );
  }

  @override
  Widget build(BuildContext context) {
    final status = _status;
    if (!_ready) {
      return const Scaffold(title: 'FlClash Wrt', body: SizedBox.shrink());
    }
    return Scaffold(
      title: 'FlClash Wrt',
      isLoading: _busy,
      body: SectionsView(
        bottom: context.listInsets.margin,
        children: [
          _routerSection(),
          if (status != null) ...[
            _statusSection(status),
            if (status.online) _groupsSection(),
          ],
        ],
      ),
    );
  }
}
