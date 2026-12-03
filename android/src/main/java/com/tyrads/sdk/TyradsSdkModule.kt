package com.tyrads.sdk

import android.util.Log
import android.content.Intent
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.modules.core.DeviceEventManagerModule
import com.facebook.react.bridge.LifecycleEventListener
import com.facebook.react.bridge.ActivityEventListener
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.Arguments
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import com.google.gson.Gson
import com.tyrads.sdk.Tyrads
import com.tyrads.sdk.TyradsUserInfo
import com.tyrads.sdk.TyradsMediaSourceInfo
import com.tyrads.sdk.acmo.modules.push_notifications.FCMNotifications
import com.tyrads.sdk.acmo.modules.push_notifications.TyradsNotificationListener
import com.tyrads.sdk.acmo.modules.input_models.TyradsConfig
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Window
import android.view.WindowManager
import com.facebook.react.ReactRootView
import com.facebook.react.ReactInstanceManager
import com.facebook.react.ReactApplication

class TyradsSdkModule(reactContext: ReactApplicationContext) :
  ReactContextBaseJavaModule(reactContext), ActivityEventListener, LifecycleEventListener {

  private var notificationDialog: Dialog? = null

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
  private var languageJob: Job? = null
  private val gson = Gson()

  private var cachedEvents = mutableListOf<String>()
  private var isObserving = false
  private var lastHandledIntent: Intent? = null

  override fun getName(): String {
    return NAME
  }

  init {
    reactContext.addActivityEventListener(this)
    reactContext.addLifecycleEventListener(this)
    setupNotificationListener()
  }

  override fun onHostResume() {
      val intent = currentActivity?.intent
      if (intent != null && intent != lastHandledIntent) {
          FCMNotifications.getInstance().handleNotificationIntent(intent)
          lastHandledIntent = intent
      }
  }

  override fun onHostPause() {}
  override fun onHostDestroy() {}


  override fun onActivityResult(activity: android.app.Activity?, requestCode: Int, resultCode: Int, data: Intent?) {
    // Not needed
  }

  override fun onNewIntent(intent: Intent?) {
    intent?.let {
      FCMNotifications.getInstance().handleNotificationIntent(it)
    }
  }


  private fun setupNotificationListener() {
    FCMNotifications.getInstance().setNotificationListener(object : TyradsNotificationListener {
      override fun onNotificationReceived(data: Map<String, String>) {
        val payload = mapOf(
          "type" to "received",
          "data" to data
        )
        sendEvent("PushNotificationEvent", gson.toJson(payload))
      }

      override fun onNotificationClicked(data: Map<String, String>) {
        val payload = mapOf(
          "type" to "clicked",
          "data" to data
        )
        sendEvent("PushNotificationEvent", gson.toJson(payload))
      }

      override fun onNotificationDismissed(data: Map<String, String>) {
        val payload = mapOf(
          "type" to "dismissed",
          "data" to data
        )
        sendEvent("PushNotificationEvent", gson.toJson(payload))
      }
    })
  }

  private fun sendEvent(eventName: String, data: String) {
    if (!isObserving) {
        Log.i("TyradsSDK", "JS side not ready. Caching event: $eventName")
        cachedEvents.add(data)
        return
    }

    val reactContext = reactApplicationContext
    val isActive = reactContext.hasActiveCatalystInstance()
    Log.i("TyradsSDK", "Emitting event to JS: $eventName (Bridge Active: $isActive)")
    if (isActive) {
      scope.launch {
        reactContext
          .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
          .emit(eventName, data)
      }
    }
  }

  @ReactMethod
  fun startObserving() {
    isObserving = true
    Log.d("TyradsSdkModule", "startObserving: flushing ${cachedEvents.size} events")
    
    val eventsToFlush = ArrayList(cachedEvents)
    cachedEvents.clear()
    eventsToFlush.forEach { data ->
        sendEvent("PushNotificationEvent", data)
    }

    if (languageJob?.isActive == true) return

    languageJob = scope.launch {
      Tyrads.getInstance().currentLanguageCode.collectLatest { lang ->
        sendEvent("LanguageChanged", lang)
      }
    }
  }


  @ReactMethod
  fun stopObserving() {
    isObserving = false
    languageJob?.cancel()
    languageJob = null
  }

  @ReactMethod
  fun init(apiKey: String, apiSecret: String, encKey: String?, engagementId: String?, placementId: String?, config: ReadableMap?, environment: String?, promise: Promise) {
    Tyrads.getInstance().tyradScope.launch {
      try {
        val configData = if (config != null) {
          val skipPages = if (config.hasKey("skipInitialPages")) config.getBoolean("skipInitialPages") else false
          TyradsConfig(skipInitialPages = skipPages)
        } else {
          TyradsConfig() 
        } 
        val flavor = if (environment?.equals("staging", ignoreCase = true) == true) {
          TyradsFlavors.STAGING
        } else {
          TyradsFlavors.PRODUCTION
        }
        Tyrads.getInstance().init(
          context = reactApplicationContext,
          apiKey = apiKey,
          apiSecret = apiSecret,
          encKey = encKey,
          engagementId = engagementId,
          placementId = placementId,
          config = configData,
          flavors = flavor,
          debugMode = true
        )

        val lang = Tyrads.getInstance().currentLanguageCode.value

        val result = mapOf(
          "success" to true,
          "languageCode" to lang
        )

        promise.resolve(gson.toJson(result))
      } catch (e: Exception) {
        promise.reject("INIT_ERROR", e.message)
      }
    }
  }

  @ReactMethod
  fun loginUser(userId: String, promise: Promise) {
    Tyrads.getInstance().tyradScope.launch {
      try {
        val apiHeaders = Tyrads.getInstance().loginUser(userId)
        Log.i("bmd", "apiHeaders: $apiHeaders")
        if (apiHeaders != null) {
          val jsonString = gson.toJson(apiHeaders)
          promise.resolve(jsonString)
        } else {
          promise.resolve(null)
        }
      } catch (e: Exception) {
        // Check if the exception is due to a blocked user (403)
        val message = e.message ?: ""
        val isBlockedError = message.contains("403") ||
            message.contains("ES1014") ||
            message.contains("blocked")
        if (isBlockedError) {
          Log.i("TyradsSDK", "loginUser: blocked user detected, allowing entry")
          val result = mapOf(
            "xUserId" to userId,
            "languageCode" to Tyrads.getInstance().currentLanguageCode.value,
            "premiumColor" to (Tyrads.getInstance().premiumColor ?: ""),
            "headerColor" to (Tyrads.getInstance().headerColor ?: ""),
            "mainColor" to (Tyrads.getInstance().mainColor ?: "")
          )
          promise.resolve(gson.toJson(result))
        } else {
          promise.reject("LOGIN_ERROR", e.message)
        }
      }
    }
  }

  @ReactMethod
  fun showOffers(route: String? = null, promise: Promise) {
    Tyrads.getInstance().tyradScope.launch {
      try {
        Tyrads.getInstance().showOffers(route = route, campaignID = null)
        promise.resolve(true)
      } catch (e: Exception) {
        promise.reject("SHOW_OFFERS_ERROR", e.message)
      }
    }
  }

  @ReactMethod
  fun showOfferDetails(route: String? = null, campaignID: Int? = null, promise: Promise) {
    Tyrads.getInstance().tyradScope.launch {
      try {
        Tyrads.getInstance().showOffers(route = route, campaignID = campaignID)
        promise.resolve(true)
      } catch (e: Exception) {
        promise.reject("SHOW_OFFERS_ERROR", e.message)
      }
    }
  }

  @ReactMethod
  fun changeLanguage(lang: String, promise: Promise) {
    Tyrads.getInstance().tyradScope.launch {
      try {
        Tyrads.getInstance().changeLanguage(lang)
        promise.resolve(true)
      } catch (e: Exception) {
        promise.reject("CHANGE_LANGUAGE_ERROR", e.message)
      }
    }
  }

  @ReactMethod
  fun setSDKVersion(version: String) {
    Tyrads.getInstance().setUpSDKVersion(version)
  }

  @ReactMethod
  fun setMediaSourceInfo(mediaSourceInfoMap: ReadableMap) {
    try {
      val jsonString = gson.toJson(mediaSourceInfoMap.toHashMap())
      val mediaSourceInfo = gson.fromJson(jsonString, TyradsMediaSourceInfo::class.java)
      Log.d(NAME, "Received mediaSourceInfo: $jsonString")
      Tyrads.getInstance().setMediaSourceInfo(mediaSourceInfo)
    } catch (e: Exception) {
      Log.e(NAME, "Error setting MediaSourceInfo", e)
    }
  }

  @ReactMethod
  fun setUserInfo(userInfoMap: ReadableMap) {
    try {
      val jsonString = gson.toJson(userInfoMap.toHashMap())
      val userInfo = gson.fromJson(jsonString, TyradsUserInfo::class.java)
      Log.d(NAME, "Received userInfo: $jsonString")
      Tyrads.getInstance().setUserInfo(userInfo)      
    } catch (e: Exception) {
      Log.e(NAME, "Error setting UserInfo", e)
    }
  }

  @ReactMethod
  fun isPrivacyAccepted(promise: Promise) {
    Tyrads.getInstance().tyradScope.launch {
      try {
        val result = Tyrads.getInstance().isPrivacyAccepted()
        promise.resolve(result)
      } catch (e: Exception) {
        promise.reject("PRIVACY_ERROR", e.message)
      }
    }
  }

  @ReactMethod
  fun checkOnboardingProcess(promise: Promise) {
    coroutineScope.launch {
      try {
        val result = Tyrads.getInstance().checkOnboardingProcess(reactApplicationContext)
        promise.resolve(result)
      } catch (e: Exception) {
        promise.reject("ONBOARDING_PROCESS_ERROR", e.message)
      }
    }
  }

  @ReactMethod
  fun showInAppNotification() {
    coroutineScope.launch {
      val activity = currentActivity ?: return@launch
      val dialog = Dialog(activity)
      notificationDialog = dialog
      dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
      val reactRootView = ReactRootView(activity)
      val reactInstanceManager: ReactInstanceManager? = try {
          (activity.application as? ReactApplication)?.reactNativeHost?.reactInstanceManager
      } catch (e: Exception) {
          null
      }

      if (reactInstanceManager == null) {
          Log.e("TyradsSdk", "Could not get ReactInstanceManager")
          return@launch
      }

      reactRootView.startReactApplication(
        reactInstanceManager,
        "TyradsInAppNotification",
        null
      )
      dialog.setContentView(reactRootView)
      dialog.window?.let { window ->
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setLayout(
          WindowManager.LayoutParams.MATCH_PARENT,
          WindowManager.LayoutParams.MATCH_PARENT
        )
      }
      
      dialog.show()
    }
  }

  @ReactMethod
  fun dismissInAppNotification() {
    coroutineScope.launch {
      notificationDialog?.dismiss()
      notificationDialog = null
    }
  }

  companion object {
    const val NAME = "TyradsSdk"
  }
}