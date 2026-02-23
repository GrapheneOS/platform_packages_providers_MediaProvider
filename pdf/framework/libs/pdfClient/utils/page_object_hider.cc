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

#include "page_object_hider.h"

#include "page_obj.h"

pdfClient_utils::PageObjectHider::PageObjectHider(FPDF_PAGE page,
                                                  const std::unordered_set<int>& types) {
    GetPageObjectsOfType(page, types, &page_objects_);
    SetPageObjectsVisibility(page_objects_, false);
}

pdfClient_utils::PageObjectHider::~PageObjectHider() {
    SetPageObjectsVisibility(page_objects_, true);
}
