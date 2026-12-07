Pod::Spec.new do |s|
  s.name             = 'sg_llama'
  s.version          = '0.1.0'
  s.summary          = 'Local llama.cpp notes engine bridge for Scribe Goblin.'
  s.description      = 'Flutter bridge for the pinned local notes engine.'
  s.homepage         = 'https://github.com/Sharkelot/scribe-goblin'
  s.license          = { :type => 'PolyForm Noncommercial 1.1.0', :file => '../../LICENSE' }
  s.author           = { 'Scribe Goblin' => 'owner@example.invalid' }
  s.source           = { :path => '.' }
  s.source_files     = 'Classes/**/*'
  s.dependency 'Flutter'
  s.platform = :ios, '17.0'
end
