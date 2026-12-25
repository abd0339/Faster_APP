import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';

/// The OpenStreetMap background every map in the app draws on.
class OsmTiles extends StatelessWidget {
  const OsmTiles({super.key});

  @override
  Widget build(BuildContext context) => TileLayer(
        urlTemplate: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
        userAgentPackageName: 'com.faster.app',
      );
}

/// The credit OpenStreetMap's licence asks for, in the map's corner.
class OsmAttribution extends StatelessWidget {
  const OsmAttribution({super.key});

  @override
  Widget build(BuildContext context) => Positioned(
        bottom: 4,
        right: 4,
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
          color: Colors.white.withValues(alpha: 0.7),
          child: const Text(
            '© OpenStreetMap contributors',
            style: TextStyle(fontSize: 8, color: Colors.black54),
          ),
        ),
      );
}
