package com.tyrads.sdk.acmo.modules.input_models

import androidx.annotation.Keep
import com.google.gson.annotations.SerializedName

@Keep
data class TyradsConfig(
   @SerializedName("skipInitialPages")
   val skipInitialPages: Boolean = false
)
