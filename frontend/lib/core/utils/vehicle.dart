import 'package:flutter/material.dart';

/// The picture of a driver's vehicle.
IconData vehicleIcon(String? type) => switch (type?.toUpperCase()) {
      'CAR' => Icons.directions_car_rounded,
      'TOKTOK' => Icons.electric_rickshaw_rounded,
      'VAN' => Icons.local_shipping_rounded,
      _ => Icons.two_wheeler_rounded,
    };

/// "Moto · B 123456", as far as it is known.
String vehicleText(Object? type, Object? plate) => [
      if (type is String && type.isNotEmpty)
        type[0].toUpperCase() + type.substring(1).toLowerCase(),
      if (plate is String && plate.isNotEmpty) plate,
    ].join(' · ');

/// What a driver takes along: in a word, as a picture and in a sentence.
const driverModes = {
  'PACKAGE': ('Packages', Icons.inventory_2_rounded, 'Delivering packages'),
  'PEOPLE': ('People', Icons.people_rounded, 'Driving people'),
  'HYBRID': ('Both', Icons.bolt_rounded, 'Packages and people'),
};
