/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

#ifndef MEDIAPROVIDER_PDF_JNI_PDFCLIENT_UTILS_PAGE_OBJ_H_
#define MEDIAPROVIDER_PDF_JNI_PDFCLIENT_UTILS_PAGE_OBJ_H_

#include <span>
#include <unordered_set>
#include <vector>

#include "fpdfview.h"

namespace pdfClient_utils {
void GetPageObjectsOfType(FPDF_PAGE page, const std::unordered_set<int>& types,
                          std::vector<FPDF_PAGEOBJECT>* page_objects);

void SetPageObjectsVisibility(std::span<const FPDF_PAGEOBJECT> page_objects, bool visible);
}  // namespace pdfClient_utils

#endif  // MEDIAPROVIDER_PDF_JNI_PDFCLIENT_UTILS_PAGE_OBJ_H_
