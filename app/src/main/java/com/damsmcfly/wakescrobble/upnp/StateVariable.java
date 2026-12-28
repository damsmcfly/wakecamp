// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.upnp;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

// <serviceStateTable>
//  <stateVariable sendEvents="no">
//    <name>stateVariableName</name>
//    <dataType>ui2</dataType>
//    <allowedValueRange>
//      <minimum>0</minimum>
//      <maximum>100</maximum>
//      <step>1</step>
//    </allowedValueRange>
//  </stateVariable>
//  Declarations for other state variables (if any) go here
// </serviceStateTable>
public class StateVariable extends Asset {
  static final String XML_NAME = "stateVariable";
  @Nullable
  private String name;
  @Nullable
  private Integer minimum;
  @Nullable
  private Integer maximum;

  // Native allowed range, when declared; false if this state variable has no allowedValueRange
  public boolean hasRange() {
    return (minimum != null) && (maximum != null) && (maximum > minimum);
  }

  public int getMinimum() {
    return (minimum == null) ? 0 : minimum;
  }

  public int getMaximum() {
    return (maximum == null) ? 0 : maximum;
  }

  @Nullable
  String getName() {
    return name;
  }

  @Override
  void endAccept(@NonNull URLService uRLService, @NonNull String currentTag) {
    if (currentTag.equals(XML_NAME)) {
      name = uRLService.getTag("name");
      minimum = parseInt(uRLService.getTag("minimum"));
      maximum = parseInt(uRLService.getTag("maximum"));
      // No more tags for StateVariable
      uRLService.clearTags();
    }
  }

  @Nullable
  private Integer parseInt(@Nullable String value) {
    try {
      return (value == null) ? null : Integer.valueOf(value);
    } catch (NumberFormatException numberFormatException) {
      return null;
    }
  }
}