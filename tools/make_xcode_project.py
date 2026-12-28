"""Writes ios/Papyrio.xcodeproj and Info.plist without XcodeGen (same settings as ios/project.yml), so that the project opens in Xcode right away."""
import os, re, plistlib, hashlib, shutil, sys
IOS = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), '../ios'))
import yaml
Y = yaml.safe_load(open(os.path.join(IOS, 'project.yml'), encoding='utf8')); T = Y['targets']['Papyrio']; B = Y['settings']['base']
uid = lambda s: hashlib.md5(s.encode()).hexdigest()[:24].upper(); q = lambda s: '"' + str(s).replace('\\', '\\\\').replace('"', '\\"') + '"'
info = dict(CFBundleDevelopmentRegion='en', CFBundleExecutable='$(EXECUTABLE_NAME)', CFBundleIdentifier='$(PRODUCT_BUNDLE_IDENTIFIER)', CFBundleInfoDictionaryVersion='6.0', CFBundleName='$(PRODUCT_NAME)', CFBundlePackageType='APPL', LSRequiresIPhoneOS=True) | T['info']['properties']
plistlib.dump(info, open(os.path.join(IOS, 'Papyrio/Info.plist'), 'wb'))
src = sorted(f for f in os.listdir(os.path.join(IOS, 'Papyrio')) if f.endswith('.swift')); O = []
def ob(key, isa, /, **k):
    i = uid(key); O.append(f'\t\t{i} = {{isa = {isa}; ' + ' '.join(f'{a} = {b};' for a, b in k.items()) + ' };'); return i
L = lambda xs: '(' + ', '.join(xs) + ')'
def files(group, items, path):
    refs, builds = [], []
    for name, kind, p in items:
        r = ob('ref' + group + name, 'PBXFileReference', lastKnownFileType=kind, name=q(name), path=q(p), sourceTree=q('<group>')); refs.append(r); builds.append(ob('build' + group + name, 'PBXBuildFile', fileRef=r))
    return refs, builds
sr, sb = files('app', [(f, 'sourcecode.swift', f) for f in src], '')
rr, rb = files('res', [('Assets.xcassets', 'folder.assetcatalog', 'Assets.xcassets'), ('PrivacyInfo.xcprivacy', 'text.xml', 'PrivacyInfo.xcprivacy'), ('Web', 'folder', 'Web'), ('fonts', 'folder', '../../desktop/assets/fonts'), ('dict', 'folder', '../../desktop/assets/dict'), ('reader', 'folder', '../../desktop/assets/reader')], '')
ur, ub = files('ui', [('PapyrioUITests.swift', 'sourcecode.swift', 'PapyrioUITests.swift')], '')
app = ob('app.product', 'PBXFileReference', explicitFileType='wrapper.application', includeInIndex=0, path='Papyrio.app', sourceTree='BUILT_PRODUCTS_DIR')
ui = ob('ui.product', 'PBXFileReference', explicitFileType='wrapper.cfbundle', includeInIndex=0, path='PapyrioUITests.xctest', sourceTree='BUILT_PRODUCTS_DIR')
g1 = ob('g1', 'PBXGroup', children=L(sr + rr), path='Papyrio', sourceTree=q('<group>')); g2 = ob('g2', 'PBXGroup', children=L(ur), path='PapyrioUITests', sourceTree=q('<group>')); g3 = ob('g3', 'PBXGroup', children=L([app, ui]), name='Products', sourceTree=q('<group>'))
g = ob('g', 'PBXGroup', children=L([g1, g2, g3]), sourceTree=q('<group>'))
def configs(name, common):
    c = []
    for k in ('Debug', 'Release'):
        s = dict(common)
        if name == 'project': s |= dict(ALWAYS_SEARCH_USER_PATHS='NO', CLANG_ENABLE_MODULES='YES', ENABLE_STRICT_OBJC_MSGSEND='YES', SDKROOT='iphoneos', IPHONEOS_DEPLOYMENT_TARGET='15.0', PRODUCT_NAME='$(TARGET_NAME)') | (dict(ONLY_ACTIVE_ARCH='YES', ENABLE_TESTABILITY='YES', GCC_OPTIMIZATION_LEVEL='0', SWIFT_OPTIMIZATION_LEVEL='-Onone', SWIFT_ACTIVE_COMPILATION_CONDITIONS='DEBUG', DEBUG_INFORMATION_FORMAT='dwarf') if k == 'Debug' else dict(SWIFT_COMPILATION_MODE='wholemodule', SWIFT_OPTIMIZATION_LEVEL='-O', VALIDATE_PRODUCT='YES'))
        yes = lambda v: {True: 'YES', False: 'NO'}.get(v, v) if isinstance(v, bool) else v
        c.append(ob(name + k, 'XCBuildConfiguration', buildSettings='{' + ' '.join(f'{a} = {q(yes(b))};' for a, b in s.items()) + '}', name=k))
    return ob(name + 'list', 'XCConfigurationList', buildConfigurations=L(c), defaultConfigurationIsVisible=0, defaultConfigurationName='Release')
ph = lambda n, isa, fs: ob(n, isa, buildActionMask=2147483647, files=L(fs), runOnlyForDeploymentPostprocessing=0)
P = uid('project')
t1 = ob('app.target', 'PBXNativeTarget', buildConfigurationList=configs('app', dict(T['settings']['base'], INFOPLIST_FILE='Papyrio/Info.plist', CODE_SIGN_STYLE='Automatic', LD_RUNPATH_SEARCH_PATHS='$(inherited) @executable_path/Frameworks')),
        buildPhases=L([ph('s1', 'PBXSourcesBuildPhase', sb), ph('f1', 'PBXFrameworksBuildPhase', []), ph('r1', 'PBXResourcesBuildPhase', rb)]), buildRules='()', dependencies='()', name='Papyrio', productName='Papyrio', productReference=app, productType=q('com.apple.product-type.application'))
px = ob('proxy', 'PBXContainerItemProxy', containerPortal=P, proxyType=1, remoteGlobalIDString=t1, remoteInfo='Papyrio'); dep = ob('dep', 'PBXTargetDependency', target=t1, targetProxy=px)
t2 = ob('ui.target', 'PBXNativeTarget', buildConfigurationList=configs('ui', dict(Y['targets']['PapyrioUITests']['settings']['base'], TEST_TARGET_NAME='Papyrio', CODE_SIGN_STYLE='Automatic', LD_RUNPATH_SEARCH_PATHS='$(inherited) @executable_path/Frameworks @loader_path/Frameworks')),
        buildPhases=L([ph('s2', 'PBXSourcesBuildPhase', ub), ph('f2', 'PBXFrameworksBuildPhase', [])]), buildRules='()', dependencies=L([dep]), name='PapyrioUITests', productName='PapyrioUITests', productReference=ui, productType=q('com.apple.product-type.bundle.ui-testing'))
ob('project', 'PBXProject', attributes='{BuildIndependentTargetsInParallel = YES; TargetAttributes = {' + f'{t2} = {{TestTargetID = {t1}; }}; ' + '}; }', buildConfigurationList=configs('project', B), compatibilityVersion=q('Xcode 14.0'), developmentRegion='en', hasScannedForEncodings=0, knownRegions='(en, tr, Base)', mainGroup=g, productRefGroup=g3, projectDirPath='""', projectRoot='""', targets=L([t1, t2]))
D = os.path.join(IOS, 'Papyrio.xcodeproj'); os.makedirs(D + '/xcshareddata/xcschemes', exist_ok=True)
open(D + '/project.pbxproj', 'w', encoding='utf8').write('// !$*UTF8*$!\n{\n\tarchiveVersion = 1;\n\tclasses = {};\n\tobjectVersion = 56;\n\tobjects = {\n' + '\n'.join(O) + f'\n\t}};\n\trootObject = {P};\n}}\n')
br = lambda t, n: f'<BuildableReference BuildableIdentifier="primary" BlueprintIdentifier="{t}" BuildableName="{n}" BlueprintName="{n.split(".")[0]}" ReferencedContainer="container:Papyrio.xcodeproj"/>'
def scheme(name, args=''):
    open(D + '/xcshareddata/xcschemes/' + name + '.xcscheme', 'w', encoding='utf8').write(f'''<?xml version="1.0" encoding="UTF-8"?>
<Scheme LastUpgradeVersion="2600" version="1.7"><BuildAction parallelizeBuildables="YES" buildImplicitDependencies="YES"><BuildActionEntries><BuildActionEntry buildForTesting="YES" buildForRunning="YES" buildForProfiling="YES" buildForArchiving="YES" buildForAnalyzing="YES">{br(t1, "Papyrio.app")}</BuildActionEntry></BuildActionEntries></BuildAction>
<TestAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" shouldUseLaunchSchemeArgsEnv="YES"><Testables><TestableReference skipped="NO">{br(t2, "PapyrioUITests.xctest")}</TestableReference></Testables></TestAction>
<LaunchAction buildConfiguration="Debug" selectedDebuggerIdentifier="Xcode.DebuggerFoundation.Debugger.LLDB" selectedLauncherIdentifier="Xcode.DebuggerFoundation.Launcher.LLDB" launchStyle="0" useCustomWorkingDirectory="NO" ignoresPersistentStateOnLaunch="NO" debugDocumentVersioning="YES" allowLocationSimulation="YES"><BuildableProductRunnable runnableDebuggingMode="0">{br(t1, "Papyrio.app")}</BuildableProductRunnable>{args}</LaunchAction></Scheme>
''')
scheme('Papyrio')
# starts with an empty library and the books of a folder; only for the simulator
if len(sys.argv) > 2: scheme('Papyrio Deneme', '<CommandLineArguments>' + ''.join(f'<CommandLineArgument argument="{a}" isEnabled="YES"/>' for a in ('-sample', sys.argv[2])) + '</CommandLineArguments>')
print('written', D)
