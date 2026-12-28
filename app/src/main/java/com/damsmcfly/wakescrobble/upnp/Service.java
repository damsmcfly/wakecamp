// Copyright (c) 2018-2026 Stephane Treuchot (RadioUpnp). MIT License, see LICENSE.

package com.damsmcfly.wakescrobble.upnp;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;

@SuppressWarnings("unused")
// <actionList>
//  <action>
//    <name>actionName</name>
//    <argumentList>
//      <argument>
//        <name>formalParameterName</name>
//        <direction>in xor out</direction>
//        <relatedStateVariable>stateVariableName</relatedStateVariable>
//      </argument>
//      Declarations for other arguments (if any) go here
//    </argumentList>
//  </action>
//  Declarations for other actions (if any) go here
// </actionList>
public class Service extends Asset {
  static final String XML_TAG = "service";
  static final String SERVICE_TYPE = "serviceType";
  static final String SERVICE_ID = "serviceId";
  static final String SCPDURL = "SCPDURL";
  static final String CONTROL_URL = "controlURL";
  private static final String LOG_TAG = Service.class.getSimpleName();
  @NonNull
  private final Device device;
  @NonNull
  private final URL baseURL;
  @NonNull
  private final String serviceType;
  @NonNull
  private final String serviceId;
  @NonNull
  private final URI controlURL;
  @NonNull
  private final URI descriptionURL;
  private final Set<Action> actions = new HashSet<>();
  private final Set<StateVariable> stateVariables = new HashSet<>();
  @Nullable
  private Action currentAction;
  @Nullable
  private StateVariable currentStateVariable;

  // Service does not call setOnError(); isOnError() is always false
  public Service(
    @NonNull Device device,
    @NonNull URL baseURL,
    @NonNull String serviceType,
    @NonNull String serviceId,
    @NonNull URI descriptionURL,
    @NonNull URI controlURL)
    throws IOException, XmlPullParserException, URISyntaxException {
    this.device = device;
    this.baseURL = baseURL;
    this.serviceType = serviceType;
    this.serviceId = serviceId;
    this.controlURL = controlURL;
    this.descriptionURL = descriptionURL;
    // Fetch content
    hydrate(new URLService(baseURL, this.descriptionURL));
  }

  @NonNull
  public Device getDevice() {
    return device;
  }

  @Nullable
  public Action getAction(@NonNull String actionName) {
    return actions.stream().filter(action -> action.hasName(actionName)).findFirst().orElse(null);
  }

  @Nullable
  public StateVariable getStateVariable(@NonNull String stateVariableName) {
    return stateVariables.stream()
      .filter(stateVariable -> stateVariableName.equals(stateVariable.getName()))
      .findFirst()
      .orElse(null);
  }

  @NonNull
  URL getBaseURL() {
    return baseURL;
  }

  @NonNull
  String getServiceType() {
    return serviceType;
  }

  @NonNull
  String getServiceId() {
    return serviceId;
  }

  @NonNull
  URI getControlURL() {
    return controlURL;
  }

  @NonNull
  URI getDescriptionURL() {
    return descriptionURL;
  }

  @NonNull
  URI getActualControlURI() throws URISyntaxException {
    return baseURL.toURI().resolve(controlURL);
  }

  @NonNull
  Set<Action> getActions() {
    return actions;
  }

  @Override
  void startAccept(@NonNull URLService urlService, @NonNull String currentTag) {
    switch (currentTag) {
      case Action.XML_NAME:
        currentAction = new Action(this);
        break;
      case StateVariable.XML_NAME:
        currentStateVariable = new StateVariable();
        break;
      default:
        // Nothing to do
    }
    final Action action = currentAction;
    if (action != null) {
      action.startAccept(urlService, currentTag);
    }
  }

  @Override
  void endAccept(@NonNull URLService urlService, @NonNull String currentTag) {
    // Process Action, if any
    final Action action = currentAction;
    if (action != null) {
      action.endAccept(urlService, currentTag);
      // Action complete?
      if (currentTag.equals(Action.XML_NAME)) {
        if (action.isOnError()) {
          // No setOnError() here as we want to tolerate incomplete service
          Log.e(LOG_TAG, "enAccept: try to add an incomplete Action to: " + serviceType);
        } else {
          actions.add(action);
        }
        currentAction = null;
      }
      return;
    }
    // Process StateVariable, if any
    final StateVariable stateVariable = currentStateVariable;
    if (stateVariable != null) {
      stateVariable.endAccept(urlService, currentTag);
      // StateVariable complete?
      if (currentTag.equals(StateVariable.XML_NAME)) {
        // Incomplete allowedValueRange is tolerated: not every state variable declares one
        stateVariables.add(stateVariable);
        currentStateVariable = null;
      }
    }
  }
}