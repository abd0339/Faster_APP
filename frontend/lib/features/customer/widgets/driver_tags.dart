import 'package:flutter/material.dart';

/// What a customer can say about a driver with one tap. The names are the
/// server's.
const driverCompliments = <String, (String, IconData)>{
  'FRIENDLY': ('Friendly', Icons.sentiment_very_satisfied_rounded),
  'CAREFUL': ('Handled with care', Icons.volunteer_activism_rounded),
  'ON_TIME': ('Right on time', Icons.bolt_rounded),
  'CLEAR': ('Easy to reach', Icons.record_voice_over_rounded),
};

const driverProblems = <String, (String, IconData)>{
  'LATE': ('Too late', Icons.hourglass_bottom_rounded),
  'NOT_FRIENDLY': ('Not friendly', Icons.sentiment_dissatisfied_rounded),
  'NOT_CAREFUL': ('Not careful', Icons.broken_image_rounded),
  'HARD_TO_REACH': ('Hard to reach', Icons.phone_missed_rounded),
  'WRONG_AMOUNT': ('Asked for a wrong amount', Icons.money_off_rounded),
};

String driverTagLabel(String tag) =>
    (driverCompliments[tag] ?? driverProblems[tag])?.$1 ?? tag;
