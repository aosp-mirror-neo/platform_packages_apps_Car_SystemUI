#
# Copyright (C) 2023 The Android Open-Source Project
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#      http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
#

PRODUCT_PACKAGES += \
    CarSystemUIControllsSystemBarInsetsRRO \
    CarSystemUISystemBarPersistcyBarPolicy \
    CarSystemUISystemBarPersistcyImmersive \
    CarSystemUISystemBarPersistcyImmersiveWithNav \
    CarSystemUISystemBarPersistcyNonImmersive \
    CarSystemUIBottomRRO \
    CarSystemUIBottomRoundedRRO \
    CarSystemUILeftRRO \
    CarSystemUIRightRRO \
    CarSystemUIStatusBarTranslucent \
    CarSystemUINavBarTranslucent

# DEWD samples
PRODUCT_PACKAGES += \
    DewdLandAospRRO \
    DewdPortAospRRO \
    DewdDynamicAospRRO \
    DewdSplitAospRRO \
    DewdSplitTwoWayAospRRO \
    MinimizedControlsDynamicRRO \

# Reference sample RROs
PRODUCT_PACKAGES += \
    CarReferenceLargePortRRO \
    CarReferenceLargeLandRRO \
    CarReferenceSmallLandRRO \
    CarReferenceClusterLargeLandRRO \
    CarReferenceDynamicRRO \
    CarReferencePassengerRRO

# Determine the value for ro.boot.car.dewd.config
DEWD_CONFIG := dynamic
ifeq ($(RELEASE_CAR_SYS_EXP_PRISM_V1),true)
# TODO(b/522917621): remove the check below when rollouting out prism to md and cw.
  ifeq ($(findstring cw,$(TARGET_PRODUCT))$(findstring md,$(TARGET_PRODUCT)),)
    # "cw" or "md" is NOT found in TARGET_PRODUCT
    DEWD_CONFIG := maindynamic
  endif
endif

# Disable the scalableUI on cf_x86_64_only_auto_md by default and enable with other prism config
ifneq ($(findstring cf_x86_64_only_auto_md,$(TARGET_PRODUCT)),)
  DEWD_CONFIG := dewd_disabled
endif

# Append the property
PRODUCT_PRODUCT_PROPERTIES += \
    ro.boot.car.dewd.config=$(DEWD_CONFIG)
